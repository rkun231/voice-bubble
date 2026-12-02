package com.voicebubble.app

import android.content.Context
import kotlinx.coroutines.CancellationException
import java.io.File

/** 녹음 파일 → Groq Whisper 받아쓰기 → AI 다듬기 */
class Pipeline(private val context: Context) {

    /** text: 넣을 글, warning: 사용자에게 알릴 말 (없으면 null) */
    class Result(val text: String, val warning: String?)

    suspend fun run(audio: File): Result {
        val prefs = Prefs(context)
        val client = GroqClient(prefs.apiKey)
        val terms = prefs.termList

        val raw = client.transcribe(audio, prefs.sttModel, Prompts.whisper(terms))
        if (raw.isBlank()) return Result("", null)

        val refined = try {
            client.refine(raw, terms, prefs.llmModel)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 다듬기만 실패했으면 받아쓴 원문이라도 넣는다
            val why = (e as? GroqException)?.userMessage ?: "다듬기 단계 연결 오류"
            return Result(Prompts.removeFillers(raw), "다듬지 못해 받아쓴 원문을 넣었어요. $why")
        }
        if (refined.isBlank()) {
            return Result(Prompts.removeFillers(raw), "다듬은 결과가 비어 있어 받아쓴 원문을 넣었어요.")
        }
        val (text, usedRefined) = Prompts.choose(raw, refined)
        return Result(text, if (usedRefined) null else "다듬은 글이 원문과 너무 달라 받아쓴 원문을 넣었어요.")
    }
}
