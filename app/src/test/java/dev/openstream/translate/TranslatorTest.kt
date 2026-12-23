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
        assertEquals(listOf("안녕", "고마워 [진짜]"), parseArray("Here:\n[\"안녕\", \"고마워 [진짜]\"]"))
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

    // Seen on the phone: 背番号九十 (uniform number 90) came out as 등번호 9번.
    @Test fun subtitlePromptReadsKanjiNumbers() {
        assertTrue(subtitlePrompt(emptyList()).contains("Numbers come written in kanji: 九十 is 90, 二十三 is 23."))
    }

    // Seen on the phone: the same pitcher came out as 도고 in one batch and 토고 in another.
    @Test fun subtitlePromptSpellsJapaneseNamesOneWay() {
        assertTrue(subtitlePrompt(emptyList()).contains("A name starting with a k or t sound takes ㄱ or ㄷ (戸郷 도고, 加藤 가토); spell each name the same way every time."))
    }

    // Seen on the phone: "なかなかサインが決まらないという" + "シーンもありましたが" became "…상황도 있었지만" + "장면도 있었는데".
    @Test fun subtitlePromptKeepsASentenceRunningAcrossLines() {
        assertTrue(subtitlePrompt(emptyList()).contains("A sentence often runs across lines: translate only what each line says, so the Korean reads on from one line to the next without saying anything twice."))
    }

    // Seen on the phone: 二塁間 became "2루 간", 序盤 "3회 초", 引っ張って "끌고 가며".
    @Test fun subtitlePromptKnowsBaseballTerms() {
        assertTrue(subtitlePrompt(emptyList()).contains("二塁間 1·2루간, 三遊間 3·유간, 序盤 초반, 引っ張る 당겨 치다, ピッチャー返し 투수 강습 타구, 二巡目 타순 두 바퀴째"))
    }

    @Test fun subtitleRequestSendsContextApart() {
        assertEquals("""{"before":["前"],"lines":["高橋","逆転"]}""", subtitleRequest(listOf("高橋", "逆転"), listOf("前")))
    }

    // Seen on the phone: in a video named for マルティネス the recogniser wrote 松本剛 as 舛本剛 and the Korean kept it.
    @Test fun subtitleRequestCarriesTheVideosTitle() {
        assertEquals(
            """{"title":"マルティネス好投集","before":[],"lines":["守護神"]}""",
            subtitleRequest(listOf("守護神"), emptyList(), "マルティネス好投集"),
        )
        assertTrue(subtitlePrompt(emptyList()).contains("\"title\""))
    }

    @Test fun rejectsAReplyWithoutAnArray() {
        assertThrows(TranslationException::class.java) { parseArray("sorry, no") }
    }

    // Seen on the phone: for a long Japanese title the model sent it back as it was, said so, then sent the Korean
    // in a second array; reading from the first [ to the last ] failed, so the title was never translated.
    @Test fun readsTheLastArrayWhenTheModelCorrectsItself() {
        val reply = "[\"大津亮介の神フィールディングに絶賛の嵐！\"]\n\nWait, that repeats the input unchanged, which is wrong. " +
            "The required output is a Korean translation. Let me correct that.\n\n[\"오쓰 료스케의 신 수비에 극찬의 폭풍!\"]"
        assertEquals(listOf("오쓰 료스케의 신 수비에 극찬의 폭풍!"), parseArray(reply))
    }

    @Test fun aBracketedNumberInsideAStringIsNotTakenForTheArray() {
        assertEquals(listOf("에피소드 [2]", "끝"), parseArray("[\"에피소드 [2]\", \"끝\"]"))
    }

    @Test fun readsLastArrayEvenWhenStringsContainBrackets() {
        val reply = "[\"첫 번째 [1]\"]\nLet me fix that:\n[\"수정 [1]\", \"완료 [2]\"]"
        assertEquals(listOf("수정 [1]", "완료 [2]"), parseArray(reply))
    }

    @Test fun rejectsMalformedReplyTextJson() {
        assertThrows(TranslationException::class.java) { replyText("{not json") }
        assertThrows(TranslationException::class.java) { replyText("""{"content":"not-an-array"}""") }
        assertThrows(TranslationException::class.java) { replyText("""{"content":[123]}""") }
    }

    @Test fun subtitlePromptSanitizesGlossaryNewlines() {
        val prompt = subtitlePrompt(listOf(dev.openstream.subtitles.GlossaryEntry("高橋\n遥人", "다카하시\r\n하루토", "투수\n좌완")))
        assertTrue(prompt.contains("高橋 遥人 → 다카하시 하루토 (투수 좌완)"))
    }
}
