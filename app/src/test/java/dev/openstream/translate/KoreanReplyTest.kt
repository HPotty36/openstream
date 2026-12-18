package dev.openstream.translate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Translations kept on the phone from before the fix are checked with the same rule, so Chinese ones are asked for again.
class KoreanReplyTest {
    @Test fun aChineseTitleForAJapaneseOneIsNotKorean() {
        assertFalse(isKoreanReply("中田翔が参戦？山口航輝の大量ホームラン", "中田翔参与？山口航辉大量全垒打", TextKind.TEXT))
    }

    @Test fun aChineseTitleForASpanishOneIsNotKorean() {
        assertFalse(isKoreanReply("Sorteo de la Copa del Rey juvenil 2026/27", "西班牙国王杯青少年组冠军赛抽签 | 2026/27赛", TextKind.TEXT))
    }

    @Test fun aKoreanTitleIsKorean() {
        assertTrue(isKoreanReply("Sorteo de la Copa del Rey juvenil", "코파 델 레이 유스 대진 추첨", TextKind.TEXT))
    }

    @Test fun aTitleHandedBackAsItWasIsNotKorean() {
        assertFalse(isKoreanReply("Ülkemize gelip teşekkürler", "Ülkemize gelip teşekkürler", TextKind.TEXT))
    }

    @Test fun aNameInKanaIsNotKoreanButOneInLatinLettersMayStay() {
        assertFalse(isKoreanReply("パーソル パ・リーグTV", "パーソル パ・リーグTV", TextKind.NAME))
        assertTrue(isKoreanReply("Fútbol Clásico", "Fútbol Clásico", TextKind.NAME))
    }

    @Test fun aTextThatNeededNoTranslationIsLeftAlone() {
        assertTrue(isKoreanReply("오늘 경기 하이라이트", "오늘 경기 하이라이트", TextKind.TEXT))
    }
}
