package com.voicebubble.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** PC 받아쓰기 앱(voice-dictation)의 tests/test_dictionary.py와 같은 예로, 바꾸기 결과가 PC와 같은지 본다 */
class GlossaryTest {

    private val g = Glossary.parse(
        """
        Claude Code <- 클로드 코드, 클로즈 코드
        SK 아이젠 <- skizen, 에스케이 아이젠, 아이젠
        교통약자 <- 교통역자
        """.trimIndent()
    )

    // ───────────── PC와 같은 예 ─────────────

    @Test
    fun replacesSoundsLike() {
        assertEquals("Claude Code에서 SK 아이젠 폴더 열어줘", g.apply("클로즈 코드에서 skizen 폴더 열어줘"))
        assertEquals("교통약자 택시", g.apply("교통역자 택시"))
    }

    @Test
    fun ignoresSpacing() {
        assertEquals("Claude Code 켜 줘", g.apply("클로드코드 켜 줘"))
    }

    @Test
    fun ignoresLatinCase() {
        assertEquals("SK 아이젠 지원서", g.apply("SKIZEN 지원서"))
    }

    @Test
    fun fixesSpacingOfWriteForm() {
        assertEquals("SK 아이젠 지원서", g.apply("SK아이젠 지원서"))
        assertEquals("Claude Code 좋아", g.apply("claude code 좋아"))
    }

    @Test
    fun leavesCorrectTextAlone() {
        assertEquals("SK 아이젠에 지원했어", g.apply("SK 아이젠에 지원했어"))
        assertEquals("Claude Code 좋아", g.apply("Claude Code 좋아"))
    }

    @Test
    fun replacesShortVariantAtWordStart() {
        assertEquals("SK 아이젠 지원", g.apply("아이젠 지원"))
    }

    @Test
    fun prefersLongerVariant() {
        assertEquals("SK 아이젠 지원", g.apply("에스케이 아이젠 지원"))
        assertEquals("SK 아이젠 지원", g.apply("에스케이아이젠 지원"))
    }

    @Test
    fun doesNotTouchInsideWords() {
        assertEquals("다이아이젠", g.apply("다이아이젠"))
        assertEquals("skizens", g.apply("skizens"))
    }

    @Test
    fun emptyCases() {
        assertEquals("아무 말", Glossary.parse("").apply("아무 말"))
        assertEquals("", g.apply(""))
    }

    // ───────────── 단어장 읽기 ─────────────

    @Test
    fun parseSkipsCommentsAndBlankLines() {
        val p = Glossary.parse("# 메모\n\n홍길동\n  가압류  \n")
        assertEquals(listOf("홍길동", "가압류"), p.writes)
    }

    @Test
    fun parseAcceptsUnicodeArrowAndCommas() {
        val p = Glossary.parse("소멸시효 ← 소멸 시요，소멸 시호")
        assertEquals(listOf("소멸시효"), p.writes)
        assertEquals(listOf("소멸 시요", "소멸 시호"), p.terms[0].soundsLike)
        assertEquals("소멸시효가 지났어요", p.apply("소멸 시요가 지났어요"))
    }

    @Test
    fun parseMergesDuplicatesIgnoringCase() {
        val p = Glossary.parse("Claude Code <- 클로드 코드\nclaude code <- 클로즈 코드, 클로드 코드, Claude Code")
        assertEquals(listOf("Claude Code"), p.writes)
        assertEquals(listOf("클로드 코드", "클로즈 코드"), p.terms[0].soundsLike)
    }

    @Test
    fun parseNormalizesSpaces() {
        val p = Glossary.parse("  SK   아이젠   <-   에스케이   아이젠 ")
        assertEquals(listOf("SK 아이젠"), p.writes)
        assertEquals(listOf("에스케이 아이젠"), p.terms[0].soundsLike)
    }

    @Test
    fun regexSpecialCharactersAreLiteral() {
        val p = Glossary.parse("C++ <- 씨플플, 씨 플러스 플러스")
        assertEquals("C++ 공부", p.apply("씨플플 공부"))
        assertEquals("C++ 공부", p.apply("씨 플러스 플러스 공부"))
        assertEquals("C 공부", p.apply("C 공부"))
    }

    @Test
    fun promptLinesShowSoundsLike() {
        val p = Glossary.parse("홍길동\n소멸시효 <- 소멸 시요")
        assertEquals("- 홍길동\n- 소멸시효 (잘못 들린 예: 소멸 시요)", p.promptLines())
    }
}
