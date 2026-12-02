package dev.openstream.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslatorTest {
    @Test fun offersTranslationOnlyForForeignText() {
        assertTrue(needsTranslation("This is the best video ever"))
        assertTrue(needsTranslation("これは最高です"))
        assertTrue(needsTranslation("lol 진짜"))
        assertFalse(needsTranslation("이 영상 진짜 좋네요"))
        assertFalse(needsTranslation("LCK 결승 진짜 재밌었다"))
        assertFalse(needsTranslation("ㅋㅋㅋㅋ"))
        assertFalse(needsTranslation("😂😂 123"))
    }

    @Test fun translatesTitlesOnItsOwnOnlyWhenNeitherKoreanNorEnglish() {
        assertTrue(needsAutoTranslation("【ゆっくり解説】宇宙の果て"))
        assertTrue(needsAutoTranslation("东方卫视 直播"))
        assertTrue(needsAutoTranslation("Как это работает"))
        assertTrue(needsAutoTranslation("¿Qué está pasando en México?"))
        assertTrue(needsAutoTranslation("ホロライブ"))
        assertFalse(needsAutoTranslation("How Voyager Changed Our View of the Solar System"))
        assertFalse(needsAutoTranslation("Pokémon Legends Z-A review"))
        assertFalse(needsAutoTranslation("침착맨 고민상담소"))
        assertFalse(needsAutoTranslation("LCK 결승 하이라이트 | T1 vs GEN"))
        assertFalse(needsAutoTranslation("🔥🔥 2026 !!"))
        // A Korean title quoting a word in Japanese is still a Korean title.
        assertFalse(needsAutoTranslation("일본 여행 브이로그 (東京)"))
    }

    @Test fun readsTheReplyEvenWithTextAroundIt() {
        assertEquals(listOf("안녕", "고마워 [진짜]"), parseTranslations("Here:\n[\"안녕\", \"고마워 [진짜]\"]", 2))
    }

    // Seen on the phone: claude-haiku-5-5 answers with an empty thinking block before the text.
    @Test fun readsTheTextAfterAThinkingBlock() {
        val body = """{"content":[{"type":"thinking","thinking":"","signature":"x"},{"type":"text","text":"[\"안녕\"]"}]}"""
        assertEquals("""["안녕"]""", replyText(body))
        assertEquals("""["a"]""", replyText("""{"content":[{"type":"text","text":"[\"a\"]"}]}"""))
    }

    // Subtitles take any number of lines back: the queue asks again in halves when the count is off.
    @Test fun readsASubtitleReplyOfAnyLength() {
        assertEquals(listOf("가", "나", "다"), parseArray("Here:\n[\"가\", \"나\", \"다\"]"))
    }

    @Test fun subtitlePromptCarriesTheGlossary() {
        val prompt = subtitlePrompt(listOf(dev.openstream.subtitles.GlossaryEntry("高橋遥人", "다카하시 하루토", "한신 투수")))
        assertTrue(prompt.endsWith("Use these Korean spellings:\n高橋遥人 → 다카하시 하루토 (한신 투수)"))
        assertFalse(subtitlePrompt(emptyList()).contains("Use these"))
    }

    // Seen on the phone: told to read the recognised Japanese by sound, the model once answered with corrected Japanese.
    @Test fun subtitlePromptAsksForKoreanOnly() {
        assertTrue(subtitlePrompt(emptyList()).contains("Every element of the reply is Korean; never return the Japanese, even corrected."))
    }

    @Test fun subtitleRequestSendsContextApart() {
        assertEquals("""{"before":["前"],"lines":["高橋","逆転"]}""", subtitleRequest(listOf("高橋", "逆転"), listOf("前")))
    }

    @Test fun rejectsAReplyOfTheWrongLength() {
        assertThrows(TranslationException::class.java) { parseTranslations("[\"안녕\"]", 2) }
        assertThrows(TranslationException::class.java) { parseTranslations("sorry, no", 1) }
    }
}
