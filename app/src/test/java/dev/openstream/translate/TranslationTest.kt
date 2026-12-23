package dev.openstream.translate

import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationTest {
    @Test fun aTranslationIsShown() {
        assertEquals(Translation.Done("안녕하세요"), translationOf("hello there", "안녕하세요"))
    }

    // Seen on the phone: a Turkish comment came back unchanged, showed under itself, and offered only 번역 숨기기.
    @Test fun aTextThatCameBackUnchangedCanBeAskedForAgain() {
        assertEquals(Translation.Failed("번역하지 못했습니다."), translationOf("Ülkemize gelip", "Ülkemize gelip"))
        assertEquals(Translation.Failed("번역하지 못했습니다."), translationOf("hello", "   "))
        assertEquals(Translation.Failed("번역하지 못했습니다."), translationOf("hello", " hello "))
    }
}
