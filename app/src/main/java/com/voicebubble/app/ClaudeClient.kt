package com.voicebubble.app

import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Anthropic 서버가 오류를 돌려줬을 때. userMessage는 화면에 그대로 보여 줄 문장. */
class ClaudeException(val code: Int, val userMessage: String) : Exception(userMessage)

/**
 * Anthropic Claude API(Messages API)에 직접 연결한다. 다듬기를 Claude로 골랐을 때만 쓴다.
 * 받아쓰기는 계속 Groq Whisper가 한다.
 *
 * 요청 모양 (Anthropic 문서 그대로):
 *   POST https://api.anthropic.com/v1/messages
 *   머리글: x-api-key, anthropic-version: 2026-10-21, content-type: application/json
 *   본문: model, max_tokens, system, messages, output_config.effort
 * Claude Haiku 5.5는 temperature를 보내면 거절하고(400), 생각(thinking)을 기본으로 한다.
 * 그래서 temperature는 보내지 않고, 생각은 짧게 하도록 effort만 low로 둔다.
 */
class ClaudeClient(private val apiKey: String) {

    /** 키가 맞는지, 그 모델을 이 계정에서 쓸 수 있는지 확인한다. 모델 정보만 묻는 것이라 요금이 들지 않는다. */
    suspend fun checkModel(model: String) {
        val url = BASE.toHttpUrl().newBuilder()
            .addPathSegment("models")
            .addPathSegment(model.trim())
            .build()
        val request = Request.Builder().url(url).anthropicHeaders().get().build()
        Http.send(request, ::errorFor)
    }

    /** 받아쓴 원문을 다듬는다 (지시문·예시는 Prompts.instruction에서 만든 것) */
    suspend fun refine(raw: String, instruction: Prompts.Instruction, model: String): String {
        val messages = JSONArray()
        for ((input, output) in instruction.examples) {
            messages.put(message("user", Prompts.wrap(input)))
            messages.put(message("assistant", output))
        }
        // 마지막은 늘 사용자 차례로 끝낸다 (Claude는 답을 미리 채워 두는 것을 받지 않는다)
        messages.put(message("user", Prompts.wrap(raw)))

        val payload = JSONObject()
            .put("model", model)
            // 생각한 분량도 여기에 들어가므로 넉넉히 준다
            .put("max_tokens", (4096 + raw.length * 3).coerceAtMost(16_000))
            .put("system", instruction.system)
            .put("messages", messages)
            .put("output_config", JSONObject().put("effort", "low"))

        val request = Request.Builder()
            .url("$BASE/messages")
            .anthropicHeaders()
            .post(Http.json(payload))
            .build()
        val reply = JSONObject(sendWithOneRetry(request))

        // 내용을 읽기 전에 왜 멈췄는지부터 본다
        when (reply.optString("stop_reason")) {
            "refusal" -> throw ClaudeException(200, "Claude가 이 글의 교정을 거절했어요.")
            "max_tokens" -> throw ClaudeException(200, "글이 길어 Claude 교정이 중간에 끊겼어요.")
        }
        // 답은 여러 덩어리로 온다. 앞에 생각(thinking) 덩어리가 올 수 있으니 글(text) 덩어리만 모은다.
        val content = reply.optJSONArray("content") ?: JSONArray()
        val text = buildString {
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i) ?: continue
                if (block.optString("type") == "text") append(block.optString("text"))
            }
        }
        return Prompts.cleanOutput(text, raw)
    }

    /** 서버가 붐비거나(529) 잠깐 고장(5xx)이면 1초 뒤 한 번만 다시 보낸다 */
    private suspend fun sendWithOneRetry(request: Request): String = try {
        Http.send(request, ::errorFor)
    } catch (e: ClaudeException) {
        if (e.code < 500) throw e
        delay(1000)
        Http.send(request, ::errorFor)
    }

    private fun Request.Builder.anthropicHeaders(): Request.Builder = this
        .header("x-api-key", apiKey)
        .header("anthropic-version", API_VERSION)

    private fun message(role: String, content: String) =
        JSONObject().put("role", role).put("content", content)

    /** 오류는 상태 번호와 error.type, error.details.error_code로 가른다 (서버가 보낸 문장은 보여 주기만 한다) */
    private fun errorFor(code: Int, body: String): ClaudeException {
        val error = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
        val type = error?.optString("type").orEmpty()
        val errorCode = error?.optJSONObject("details")?.optString("error_code").orEmpty()
        val detail = error?.optString("message").orEmpty()
        val text = when {
            code == 401 -> "Claude(Anthropic) API 키가 올바르지 않아요. 설정에서 Claude 키를 다시 확인해 주세요."
            code == 402 || type == "billing_error" ->
                "Anthropic 선불 잔액이 부족하거나 결제에 문제가 있어요. Anthropic 콘솔에서 확인해 주세요."
            code == 403 -> "이 Anthropic 키로는 쓸 수 없어요(403). Anthropic 콘솔에서 키 권한을 확인해 주세요."
            code == 404 -> "Claude 모델을 찾을 수 없어요. 설정 화면 ‘고급’의 Claude 모델 이름을 확인해 주세요."
            code == 413 -> "글이 너무 길어 Claude에 보내지 못했어요."
            code == 429 && errorCode == "enforced_spend_limit_reached" ->
                "Anthropic 월 사용 한도에 닿았어요. Anthropic 콘솔에서 한도를 확인해 주세요."
            code == 429 -> "Claude 사용 한도를 잠시 넘었어요. 잠시 뒤 다시 해 주세요."
            code == 529 -> "Claude 서버가 붐벼요. 잠시 뒤 다시 하거나 다듬기 엔진을 Groq로 바꿔 주세요."
            code >= 500 -> "Claude 서버에 일시적인 문제가 있어요. 잠시 뒤 다시 해 주세요."
            // 잔액 부족 같은 사정이 400으로 올 때가 있어, 서버가 보낸 설명을 붙여 보여 준다
            else -> "Claude 요청이 실패했어요($code). ${detail.take(160)}"
        }
        return ClaudeException(code, text)
    }

    companion object {
        private const val BASE = "https://api.anthropic.com/v1"
        private const val API_VERSION = "2026-10-21"
    }
}
