package com.voicebubble.app

import android.content.Context
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * 녹음 파일 → Groq Whisper 받아쓰기(단어장 힌트) → 단어장 바꾸기
 * → AI 다듬기(Groq 또는 Claude, 끌 수 있음) → 단어장 바꾸기 한 번 더 → 결과 검사
 */
class Pipeline(private val context: Context) {

    /** text: 넣을 글, warning: 사용자에게 알릴 말 (없으면 null) */
    class Result(val text: String, val warning: String?)

    suspend fun run(audio: File): Result {
        val prefs = Prefs(context)
        val glossary = Glossary.parse(prefs.terms)
        val groq = GroqClient(prefs.apiKey)
        val language = prefs.sttLang

        val heard = groq.transcribe(
            audio, prefs.sttModel, Prompts.whisper(glossary.writes, prefs.field, language), language
        )
        if (heard.isBlank()) return Result("", null)
        // 단어장의 '잘못 들리는 말'을 바른 표기로 먼저 바꾼다 (PC 앱과 같은 규칙)
        val raw = glossary.apply(heard)

        if (!prefs.refineOn) return Result(Prompts.removeFillers(raw), null)

        val useClaude = prefs.engine == Prefs.ENGINE_CLAUDE
        val claudeKey = prefs.claudeKey
        if (useClaude && claudeKey.isBlank()) {
            return Result(
                Prompts.removeFillers(raw),
                "Claude 키가 없어 다듬지 못했어요. 설정에서 Claude 키를 넣거나 다듬기 엔진을 Groq로 바꿔 주세요."
            )
        }

        val instruction = Prompts.instruction(glossary, prefs.field, prefs.customRules)
        val refined = try {
            if (useClaude) ClaudeClient(claudeKey).refine(raw, instruction, prefs.claudeModel)
            else groq.refine(raw, instruction, prefs.llmModel)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 다듬기만 실패했으면 받아쓴 원문이라도 넣는다
            val why = when (e) {
                is GroqException -> e.userMessage
                is ClaudeException -> e.userMessage
                else -> "다듬기 단계 연결 오류"
            }
            return Result(Prompts.removeFillers(raw), "다듬지 못해 받아쓴 원문을 넣었어요. $why")
        }

        // AI가 단어장 표기를 놓쳤을 수 있어 한 번 더 바꾼다
        val final = glossary.apply(refined)
        val reason = Prompts.rejectReason(raw, final)
        return if (reason == null) Result(final, null)
        else Result(Prompts.removeFillers(raw), "$reason 받아쓴 원문을 넣었어요.")
    }
}
