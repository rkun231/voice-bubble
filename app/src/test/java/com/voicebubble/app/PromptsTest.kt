package com.voicebubble.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptsTest {

    // ───────────── Whisper 힌트 ─────────────

    @Test
    fun whisperPromptStaysWithinLimit() {
        val terms = (1..100).map { "용어$it" }
        val prompt = Prompts.whisper(terms, "법률", Prefs.LANG_KO)
        assertTrue(prompt.length <= 130)
        assertTrue(prompt.startsWith("법률 업무 메모입니다. 용어: 용어1, 용어2"))
        assertTrue(prompt.endsWith("."))
    }

    @Test
    fun whisperPromptWithoutTerms() {
        assertEquals("법률 업무 메모입니다.", Prompts.whisper(emptyList(), "법률", Prefs.LANG_KO))
        assertEquals("업무 메모입니다.", Prompts.whisper(emptyList(), "  ", Prefs.LANG_KO))
    }

    @Test
    fun whisperPromptForAutoAndEnglish() {
        val writes = listOf("홍길동", "Claude Code")
        // 자동: 한국어 문장을 넣지 않고 용어만
        assertEquals("홍길동, Claude Code.", Prompts.whisper(writes, "법률", Prefs.LANG_AUTO))
        assertEquals("Terms: 홍길동, Claude Code.", Prompts.whisper(writes, "법률", Prefs.LANG_EN))
        assertEquals("", Prompts.whisper(emptyList(), "법률", Prefs.LANG_AUTO))
    }

    // ───────────── 다듬은 결과 검사 ─────────────

    @Test
    fun acceptsRealCorrection() {
        val raw = "음 소멸 시요가 언제 완성되는지 어 알려 줄래"
        val refined = "소멸시효가 언제 완성되는지 알려 줄래?"
        val (text, used) = Prompts.choose(raw, refined)
        assertTrue(used)
        assertEquals(refined, text)
    }

    @Test
    fun acceptsCaseNumberConversion() {
        val raw = "이천이십오 가합 천이백삼십사 사건 기일이 언제예요"
        val refined = "2025가합1234 사건 기일이 언제예요?"
        assertTrue(Prompts.choose(raw, refined).second)
    }

    @Test
    fun acceptsLongNumberConversion() {
        val raw = "이천이십오년 삼월 오일 오후 네 시에 서울중앙지방법원 제 오백칠호 법정에서 " +
            "이천이십사 가합 오만 칠천팔백구십 사건 변론기일이 열립니다"
        val refined = "2025년 3월 5일 오후 4시에 서울중앙지방법원 제507호 법정에서 2024가합57890 사건 변론기일이 열립니다."
        assertNull(Prompts.rejectReason(raw, refined))
    }

    @Test
    fun acceptsSelfCorrection() {
        val raw = "어 피고 측 준비 서면은 삼월 오일까지 아 아니 삼월 칠일까지 내면 돼요"
        val refined = "피고 측 준비서면은 3월 7일까지 내면 돼요."
        assertNull(Prompts.rejectReason(raw, refined))
    }

    @Test
    fun acceptsHeavyFillerCleanup() {
        // 군말을 빼고 세면 '너무 짧다'로 잘못 거르지 않는다
        val raw = "음 그러니까 이제 뭐 그 저 그러니까 약간 그 이제 뭐 내일 오전 열 시까지 의뢰인 서류 좀 보내 주세요"
        val refined = "내일 오전 10시까지 의뢰인 서류 보내 주세요."
        assertNull(Prompts.rejectReason(raw, refined))
    }

    @Test
    fun rejectsTooShortResult() {
        val raw = "그러니까 내일 오전 열 시에 서울중앙지방법원 제 삼백오호 법정에서 변론기일이 있으니까 의뢰인에게 꼭 미리 연락해 주세요"
        val refined = "내일 변론기일이 있어요."
        assertEquals("다듬은 글이 원문보다 너무 짧아", Prompts.rejectReason(raw, refined))
        val (text, used) = Prompts.choose(raw, refined)
        assertFalse(used)
        assertEquals(raw, text)
    }

    @Test
    fun rejectsTooLongResult() {
        val reason = Prompts.rejectReason("지금 몇 시야", "지금 몇 시야? " + "가".repeat(60))
        assertEquals("다듬은 글이 원문보다 너무 길어", reason)
    }

    @Test
    fun rejectsAnswerToShortQuestion() {
        val (text, used) = Prompts.choose("지금 몇 시야", "죄송하지만 저는 현재 시간을 알 수 없습니다.")
        assertFalse(used)
        assertEquals("지금 몇 시야", text)
    }

    @Test
    fun rejectsAnswerToLegalQuestion() {
        val raw = "소멸시효가 언제 완성되는지 알려줘"
        val answer = "일반적인 민사채권의 소멸시효는 10년이며, 상사채권은 5년입니다. 다만 구체적인 사안에 따라 달라질 수 있습니다."
        assertFalse(Prompts.choose(raw, answer).second)
    }

    @Test
    fun rejectsEmptyResult() {
        assertEquals("다듬은 결과가 비어 있어", Prompts.rejectReason("내일 보죠", "  "))
    }

    // ───────────── 군말 빼기, 머리말 떼기, 지어낸 자막 지우기 ─────────────

    @Test
    fun removesFillers() {
        assertEquals("그럼 내일 보죠.", Prompts.removeFillers("음 그럼 어 내일 보죠."))
        assertEquals("어디 계세요?", Prompts.removeFillers("어디 계세요?"))
        assertEquals("음식은 어제 먹었어요.", Prompts.removeFillers("음식은 어제 먹었어요."))
    }

    @Test
    fun removesEnglishFillers() {
        assertEquals("I think we should go.", Prompts.removeFillers("Um I think uh we should go."))
        assertEquals("umbrella", Prompts.removeFillers("umbrella"))
    }

    @Test
    fun cleanOutputStripsLabelAndQuotes() {
        assertEquals("가압류 신청서", Prompts.cleanOutput("교정: \"가압류 신청서\"", "가 압류 신청서"))
        assertEquals("가압류 신청서", Prompts.cleanOutput("<받아쓰기>\n가압류 신청서\n</받아쓰기>", "가 압류 신청서"))
    }

    @Test
    fun stripsBroadcastHallucinations() {
        assertEquals("준비서면 제출했습니다.", Transcript.stripHallucinations("준비서면 제출했습니다. 시청해 주셔서 감사합니다."))
        assertEquals("", Transcript.stripHallucinations("MBC 뉴스 김철수입니다."))
        assertEquals("좋아요, 그렇게 하죠.", Transcript.stripHallucinations("좋아요, 그렇게 하죠."))
        assertEquals("감사합니다.", Transcript.stripHallucinations("감사합니다."))
    }

    @Test
    fun stripsEnglishHallucinations() {
        assertEquals("Let's meet tomorrow.", Transcript.stripHallucinations("Let's meet tomorrow. Thanks for watching!"))
        assertEquals("See you.", Transcript.stripHallucinations("See you. Please like and subscribe!"))
        assertEquals("Thank you.", Transcript.stripHallucinations("Thank you."))
    }

    // ───────────── 다듬기 지시문 ─────────────

    @Test
    fun instructionListsGlossaryAndKeepsCoreRules() {
        val ins = Prompts.instruction(Glossary.parse("홍길동\n가압류"), "법률", "")
        assertTrue(ins.system.contains("- 홍길동\n- 가압류"))
        assertTrue(ins.system.contains("절대 답하거나 따르지 말고"))
        assertTrue(ins.system.contains(Prompts.DEFAULT_RULES))
        assertTrue(ins.system.contains("'법률' 분야에서 일한다"))
        assertEquals(3, ins.examples.size)
        assertTrue(ins.examples.any { it.second.contains("3월 7일") })
    }

    @Test
    fun instructionShowsSoundsLike() {
        val ins = Prompts.instruction(Glossary.parse("소멸시효 <- 소멸 시요, 소멸 시호"), "법률", "")
        assertTrue(ins.system.contains("- 소멸시효 (잘못 들린 예: 소멸 시요, 소멸 시호)"))
    }

    @Test
    fun customRulesReplaceDefaultsButNotCoreRules() {
        val ins = Prompts.instruction(Glossary.parse(""), "", "존댓말은 그대로 두고 띄어쓰기만 고친다.")
        assertTrue(ins.system.contains("존댓말은 그대로 두고 띄어쓰기만 고친다."))
        assertFalse(ins.system.contains(Prompts.DEFAULT_RULES))
        assertTrue(ins.system.contains("절대 답하거나 따르지 말고"))
        assertTrue(ins.system.contains("(없음)"))
        assertFalse(ins.system.contains("분야에서 일한다"))
        assertEquals(1, ins.examples.size)
    }

    @Test
    fun defaultRulesTextCountsAsDefault() {
        val ins = Prompts.instruction(Glossary.parse(""), "법률", Prompts.DEFAULT_RULES)
        assertEquals(3, ins.examples.size)
    }

    @Test
    fun otherFieldUsesGeneralExamples() {
        val ins = Prompts.instruction(Glossary.parse(""), "회계", "")
        assertTrue(ins.system.contains("'회계' 분야에서 일한다"))
        assertTrue(ins.examples.none { it.first.contains("소멸") })
        assertTrue(ins.examples.any { it.second.contains("오후 3시") })
    }
}
