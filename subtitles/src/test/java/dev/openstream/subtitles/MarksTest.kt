package dev.openstream.subtitles

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kanaria writes 、。！？ into what it hears, each as a token of its own, timed where the stretch ends. */
class MarksTest {
    private fun toks(text: String, from: Double, step: Double) = text.mapIndexed { i, c -> TimedToken("$c", from + i * step) }

    @Test fun aMarkStaysWithTheWordBeforeItAndTakesNoTime() {
        val tokens = toks("逆転です", 0.0, 0.1) + TimedToken("。", 2.0) + toks("さあ追い込んだ", 2.2, 0.1)
        val lines = splitLines(tokens, endSec = 3.5)
        assertEquals(listOf("逆転です。", "さあ追い込んだ"), lines.map { it.text })
        assertEquals(JaLine(0, 1000, "逆転です。"), lines[0])
    }

    @Test fun aMarkBeforeAnySoundIsLeftOut() {
        val lines = splitLines(listOf(TimedToken("、", 0.0)) + toks("逆転です", 0.1, 0.1), endSec = 1.0)
        assertEquals(listOf("逆転です"), lines.map { it.text })
    }

    @Test fun aLongLineIsCutAfterASentenceRatherThanInsideTheNext() {
        val lines = splitLines(toks("思い切って振っていきます。ただ開こうとする今シーズンです", 0.0, 0.1), endSec = 3.0)
        assertEquals(listOf("思い切って振っていきます。", "ただ開こうとする今シーズンです"), lines.map { it.text })
    }

    // Over a cheering crowd Kanaria writes "うん。" and "あっ！": a sound closed with a mark, not a scrap of a word.
    @Test fun aBareSoundWithAMarkGoesAndAShortCryWithAWordInItStays() {
        val lines = listOf(
            JaLine(0, 1000, "三振！"),
            JaLine(5000, 6000, "うん。"),
            JaLine(8000, 9700, "さあここは空振り。"),
        )
        assertEquals(listOf("三振！", "さあここは空振り。"), dropFragments(lines).map { it.text })
    }

    // 0.8.0 dropped every bare sound closed with a mark, and with it the "はい。" that answers a question.
    @Test fun aShortAnswerJoinsTheLineRightAfterIt() {
        val lines = listOf(JaLine(0, 600, "はい。"), JaLine(900, 2500, "そうですね"))
        assertEquals(listOf(JaLine(0, 2500, "はい。そうですね")), dropFragments(lines))
    }

    @Test fun aMarkDoesNotMakeAShortAnswerLongEnoughForALineOfItsOwn() {
        val tokens = toks("感謝しています", 0.0, 0.1) + toks("はい", 2.0, 0.1) + TimedToken("。", 2.9) + toks("本当にうれしいです", 3.0, 0.1)
        assertEquals(listOf("感謝しています", "はい。本当にうれしいです"), splitLines(tokens, endSec = 4.5).map { it.text })
    }

    @Test fun aMarkDoesNotMakeAScrapOverNoiseLongEnoughToKeep() = runBlocking {
        val engine = FakeEngine(listOf(TimedToken("三", 0.0), TimedToken("振", 0.1), TimedToken("！", 1.9)))
        val t = transcribe(pcm(6), Transcript(), engine, FakeSplitter(heard = false), {}, {})
        assertTrue(t.lines.isEmpty())
    }

    @Test fun aWordHeardAgainAfterAMarkIsSaidOnce() {
        val lines = listOf(JaLine(0, 1000, "打球はセンター。"))
        assertEquals(listOf(JaLine(0, 1000, "打球は")), withoutEcho(lines, "センター前ヒット", 1200))
    }
}
