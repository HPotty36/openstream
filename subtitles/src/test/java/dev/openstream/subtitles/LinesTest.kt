package dev.openstream.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinesTest {
    private fun toks(text: String, from: Double, step: Double) = text.mapIndexed { i, c -> TimedToken("$c", from + i * step) }

    @Test fun breaksAtAPause() {
        val lines = splitLines(toks("タイガース", 0.0, 0.1) + toks("逆転", 1.5, 0.1), endSec = 2.0)
        assertEquals(listOf("タイガース", "逆転"), lines.map { it.text })
        assertEquals(JaLine(0, 1000, "タイガース"), lines[0])
        assertEquals(1500L, lines[1].startMs)
        assertEquals(2500L, lines[1].endMs)
    }

    @Test fun breaksAt24Characters() {
        assertEquals(listOf(24, 6), splitLines(toks("あ".repeat(30), 0.0, 0.1), 3.0).map { it.text.length })
    }

    @Test fun neverLongerThan7Seconds() {
        val lines = splitLines(toks("あ".repeat(20), 0.0, 0.45), 9.0)
        assertTrue(lines.size > 1)
        assertTrue(lines.all { it.endMs - it.startMs <= 7000 })
    }

    @Test fun fragmentsJoinOrGo() {
        val lines = listOf(JaLine(0, 900, "これ"), JaLine(1200, 3000, "高橋遥人が打った"), JaLine(9000, 9500, "返し"))
        assertEquals(listOf(JaLine(0, 3000, "これ高橋遥人が打った")), dropFragments(lines))
    }

    // Seen on the phone: "…戸郷です" + "な" (the start of なかなか) came out 7.5 s long.
    @Test fun aFragmentNeverStretchesALinePastSevenSeconds() {
        val before = listOf(JaLine(0, 6800, "青森弘前の地で見せました"), JaLine(6900, 7500, "な"))
        assertEquals(listOf(before[0]), dropFragments(before))
        val after = listOf(JaLine(1000, 1400, "な"), JaLine(1500, 8200, "かなかサインが決まらない"))
        assertEquals(listOf(after[1]), dropFragments(after))
    }

    @Test fun missedSpan() {
        assertTrue(isMissed(20.1, "これ"))
        assertFalse(isMissed(4.0, ""))
        assertFalse(isMissed(8.0, "タイガース逆転"))
    }
}
