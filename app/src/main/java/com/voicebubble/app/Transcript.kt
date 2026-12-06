package com.voicebubble.app

import org.json.JSONObject

/** Whisper 응답(verbose_json)을 글로 바꾸고, 말이 없는 구간에서 지어낸 문구를 걸러 낸다 */
object Transcript {

    fun fromVerboseJson(json: JSONObject): String {
        val segments = json.optJSONArray("segments")
        val text = if (segments != null && segments.length() > 0) {
            val parts = ArrayList<String>()
            for (i in 0 until segments.length()) {
                val s = segments.optJSONObject(i) ?: continue
                // Whisper 기본 기준: 말소리가 아닐 확률이 높고 스스로도 자신 없는 구간은 버린다
                val noSpeech = s.optDouble("no_speech_prob", 0.0)
                val avgLogProb = s.optDouble("avg_logprob", 0.0)
                if (noSpeech > 0.6 && avgLogProb < -1.0) continue
                val t = s.optString("text").trim()
                if (t.isNotEmpty()) parts.add(t)
            }
            parts.joinToString(" ")
        } else {
            json.optString("text")
        }
        return stripHallucinations(text.trim())
    }

    /** 조용한 구간에서 Whisper가 지어내곤 하는 방송 자막 문구 (글 끝에 붙었을 때만 지운다) */
    private val tails = listOf(
        Regex("""(오늘도\s*|끝까지\s*)?시청\s*해\s*주(셔서|신)\s*(여러분\s*)?(정말\s*)?감사\s*(합니다|드립니다)[.!]*$"""),
        Regex("""구독\s*(과|와|,)?\s*좋아요[^.!?]*[.!]*$"""),
        Regex("""좋아요\s*(와|과|,)\s*구독[^.!?]*[.!]*$"""),
        Regex("""(MBC|KBS|SBS|YTN|JTBC|MBN|연합)\s*뉴스\s*[가-힣]{2,4}\s*(입니다|이었습니다|였습니다)[.!]*$"""),
        Regex("""자막\s*(제공|제작)[^.!?]*[.!]*$"""),
        Regex("""다음\s*(영상|시간)에\s*(서\s*)?(만나요|뵙겠습니다|만나겠습니다)[.!]*$"""),
        // 영어로 받아쓸 때 흔한 것
        Regex("""(?i)(thank\s+you|thanks)\s+(so\s+much\s+)?for\s+watching[.!]*$"""),
        Regex("""(?i)please\s+(like\s+and\s+)?subscribe[^.!?]*[.!]*$"""),
    )

    fun stripHallucinations(text: String): String {
        var s = text.trim()
        var changed = true
        while (changed && s.isNotEmpty()) {
            changed = false
            for (pattern in tails) {
                val m = pattern.find(s) ?: continue
                if (m.range.last == s.length - 1) {
                    s = s.substring(0, m.range.first).trim()
                    changed = true
                }
            }
        }
        return s
    }
}
