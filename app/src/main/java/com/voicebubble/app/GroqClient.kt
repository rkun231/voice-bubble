package com.voicebubble.app

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** Groq 서버가 오류를 돌려줬을 때. userMessage는 화면에 그대로 보여 줄 문장. */
class GroqException(val code: Int, val userMessage: String) : Exception(userMessage)

/** Groq API (OpenAI 호환). 받아쓰기는 Whisper, 다듬기는 채팅 모델을 쓴다. */
class GroqClient(private val apiKey: String) {

    /** 키가 맞는지 확인하면서, 쓸 수 있는 모델 이름 목록을 받는다 */
    suspend fun listModels(): Set<String> {
        val request = Request.Builder()
            .url("$BASE/models")
            .header("Authorization", "Bearer $apiKey")
            .get()
            .build()
        val data = JSONObject(send(request)).optJSONArray("data") ?: JSONArray()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id") }.toSet()
    }

    /** 녹음 파일을 글로 받아 적는다. prompt에는 용어 힌트가 들어간다. */
    suspend fun transcribe(audio: File, model: String, prompt: String): String = try {
        transcribeOnce(audio, model, prompt)
    } catch (e: GroqException) {
        // prompt를 넣었을 때 가끔 500 오류가 난다는 보고가 있어, 서버 오류면 힌트 없이 한 번 더 시도한다
        if (e.code >= 500 && prompt.isNotBlank()) transcribeOnce(audio, model, "") else throw e
    }

    private suspend fun transcribeOnce(audio: File, model: String, prompt: String): String {
        val builder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", audio.name, audio.asRequestBody("audio/mp4".toMediaType()))
            .addFormDataPart("model", model)
            .addFormDataPart("language", "ko")
            .addFormDataPart("temperature", "0")
            .addFormDataPart("response_format", "verbose_json")
        if (prompt.isNotBlank()) builder.addFormDataPart("prompt", prompt)
        val request = Request.Builder()
            .url("$BASE/audio/transcriptions")
            .header("Authorization", "Bearer $apiKey")
            .post(builder.build())
            .build()
        return Transcript.fromVerboseJson(JSONObject(send(request)))
    }

    /** 받아쓴 원문을 다듬는다 (군말 제거, 띄어쓰기·문장부호, 법률 용어 우선) */
    suspend fun refine(raw: String, terms: List<String>, model: String): String {
        val messages = JSONArray()
        messages.put(message("system", Prompts.system(terms)))
        for ((input, output) in Prompts.examples) {
            messages.put(message("user", Prompts.wrap(input)))
            messages.put(message("assistant", output))
        }
        messages.put(message("user", Prompts.wrap(raw)))

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.2)
            .put("max_completion_tokens", (2048 + raw.length * 3).coerceAtMost(16_000))
        // gpt-oss는 생각하는 모델이라, 짧게 생각하게 해서 빠르게 받는다
        if (model.startsWith("openai/gpt-oss")) payload.put("reasoning_effort", "low")

        val request = Request.Builder()
            .url("$BASE/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody(JSON_TYPE))
            .build()
        val reply = JSONObject(send(request))
            .optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        val content = if (reply == null || reply.isNull("content")) "" else reply.optString("content")
        return Prompts.cleanOutput(content, raw)
    }

    private fun message(role: String, content: String) =
        JSONObject().put("role", role).put("content", content)

    /** 요청을 보내고 응답 본문을 돌려준다. 코루틴이 취소되면 요청도 바로 끊는다. */
    private suspend fun send(request: Request): String = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use { r ->
                        val body = r.body?.string().orEmpty()
                        if (!r.isSuccessful) throw errorFor(r.code, body)
                        body
                    }
                }
                if (cont.isActive) cont.resumeWith(result)
            }
        })
    }

    private fun errorFor(code: Int, body: String): GroqException {
        val detail = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }
            .getOrNull().orEmpty()
        val lower = detail.lowercase()
        val text = when {
            code == 401 -> "API 키가 올바르지 않아요. 설정에서 키를 다시 확인해 주세요."
            code == 403 -> "이 API 키로는 쓸 수 없어요(403). Groq 콘솔에서 키를 확인해 주세요."
            code == 404 || "decommission" in lower || "does not exist" in lower || "not found" in lower ->
                "모델을 찾을 수 없어요. 설정 화면 ‘고급’의 모델 이름을 확인해 주세요."
            code == 413 -> "녹음이 너무 길어요. 나눠서 말씀해 주세요."
            code == 429 -> "Groq 사용 한도를 넘었어요. 잠시 뒤 다시 해 주세요."
            code >= 500 -> "Groq 서버에 일시적인 문제가 있어요. 잠시 뒤 다시 해 주세요."
            else -> "요청이 실패했어요($code). ${detail.take(120)}"
        }
        return GroqException(code, text)
    }

    companion object {
        private const val BASE = "https://api.groq.com/openai/v1"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        private val http: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
        }
    }
}
