package com.voicebubble.app

/**
 * 단어장. PC 받아쓰기 앱(voice-dictation)과 같은 형식, 같은 바꾸기 규칙을 쓴다.
 *
 * 한 줄에 하나씩 적는다.
 *   바른표기
 *   바른표기 <- 잘못 들리는 말1, 잘못 들리는 말2
 * ('<-' 대신 '←'도 된다. '#'으로 시작하는 줄은 메모로 보고 건너뛴다.)
 * PC 단어장의 한 항목 {"write": 바른표기, "sounds_like": [잘못 들리는 말…]}과 한 줄씩 짝이 맞는다.
 *
 * 세 군데에 쓴다.
 * 1. Whisper 힌트: 받아쓸 때부터 바른 표기로 쓰게 앞쪽 표기를 알려 준다 (15강).
 * 2. 바꾸기: 받아쓴 글에서 잘못 들리는 말을 바른 표기로 바로 바꾼다.
 * 3. 다듬기 AI 지시문의 [단어장].
 *
 * 바꾸기 규칙 (PC dictionary.py의 apply와 같음)
 * - 띄어쓰기는 무시하고 찾는다: '클로드 코드' 항목은 '클로드코드'도 찾는다.
 * - 영어는 대소문자를 무시한다: 'skizen' 항목은 'SKIZEN'도 찾는다.
 * - 뒤에 붙은 조사는 그대로 둔다: '클로드코드에서' → 'Claude Code에서'.
 * - 다른 낱말 한가운데는 건드리지 않는다: '아이젠' 항목이 '다이아이젠'은 안 바꾼다.
 * - 이미 맞게 쓴 표기는 다시 바꾸지 않는다: 'SK 아이젠'은 그대로 둔다.
 */
class Glossary private constructor(val terms: List<Term>) {

    class Term(val write: String, val soundsLike: List<String>)

    /** 찾을 말(바른 표기와 잘못 들리는 말 모두) → 바른 표기. 긴 말부터. */
    private val entries: List<Pair<Regex, String>>
    private val combined: Regex?

    init {
        val all = terms.flatMap { t -> (listOf(t.write) + t.soundsLike).map { it to t.write } }
            .sortedByDescending { (variant, _) -> variant.count { !it.isWhitespace() } }
        entries = all.map { (variant, write) -> Regex(pattern(variant), RegexOption.IGNORE_CASE) to write }
        combined = if (all.isEmpty()) null
        else Regex(all.joinToString("|") { (variant, _) -> "(?:${pattern(variant)})" }, RegexOption.IGNORE_CASE)
    }

    /** 바른 표기만, 적은 순서대로 (Whisper 힌트용) */
    val writes: List<String> get() = terms.map { it.write }

    /** 받아쓴 글에서 잘못 들리는 말을 바른 표기로 바꾼다 */
    fun apply(text: String): String {
        val re = combined ?: return text
        if (text.isEmpty()) return text
        return re.replace(text) { m ->
            val found = m.value
            entries.firstOrNull { it.first.matches(found) }?.second ?: found
        }
    }

    /** 다듬기 지시문에 넣을 단어장 줄. 비어 있으면 빈 글. */
    fun promptLines(max: Int = 1000): String = terms.take(max).joinToString("\n") { t ->
        if (t.soundsLike.isEmpty()) "- ${t.write}"
        else "- ${t.write} (잘못 들린 예: ${t.soundsLike.joinToString(", ")})"
    }

    companion object {
        private const val LATIN = "0-9A-Za-z"
        private const val WORD_CHARS = LATIN + "가-힣"
        private val ARROW = Regex("""\s*(?:<-|←)\s*""")
        private val LIST_SEP = Regex("""[,，、]""")
        private val SPACES = Regex("""\s+""")

        /** 설정 칸에 적은 글을 읽는다. 같은 표기(대소문자 무시)가 두 번 나오면 하나로 합친다. */
        fun parse(text: String): Glossary {
            val writes = ArrayList<String>()
            val variants = HashMap<String, MutableList<String>>()
            val seen = HashMap<String, MutableSet<String>>()
            for (line in text.lines()) {
                val s = line.trim()
                if (s.isEmpty() || s.startsWith("#")) continue
                val parts = s.split(ARROW, limit = 2)
                val write = norm(parts[0])
                if (write.isEmpty()) continue
                val key = write.lowercase()
                if (key !in seen) {
                    writes.add(write)
                    seen[key] = mutableSetOf(key)
                    variants[key] = ArrayList()
                }
                if (parts.size > 1) {
                    for (piece in parts[1].split(LIST_SEP)) {
                        val v = norm(piece)
                        if (v.isNotEmpty() && seen.getValue(key).add(v.lowercase())) variants.getValue(key).add(v)
                    }
                }
            }
            return Glossary(writes.map { Term(it, variants.getValue(it.lowercase())) })
        }

        private fun norm(s: String): String = s.trim().split(SPACES).filter { it.isNotEmpty() }.joinToString(" ")

        /** PC dictionary.py의 _pattern과 같다: 낱말 사이 띄어쓰기는 있어도 없어도 되고, 앞은 늘 낱말 경계, 영어·숫자로 끝나면 뒤도 경계. */
        private fun pattern(variant: String): String {
            val body = variant.split(SPACES).filter { it.isNotEmpty() }.joinToString("""\s*""") { Regex.escape(it) }
            val last = variant.last()
            val endsLatin = last in '0'..'9' || last in 'A'..'Z' || last in 'a'..'z'
            val right = if (endsLatin) "(?![$LATIN])" else ""
            return "(?<![$WORD_CHARS])$body$right"
        }
    }
}
