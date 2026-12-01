package dev.openstream.subtitles

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateLinesTest {
    private val lines = (0 until 85).map { JaLine(it * 1000L, it * 1000L + 900, "l$it") }

    @Test fun batchesWithContext() = runBlocking {
        val calls = mutableListOf<Pair<List<String>, List<String>>>()
        translateLines(lines, { l, b -> calls += l to b; l.map { "ko-$it" } })
        assertEquals(listOf(40, 40, 5), calls.map { it.first.size })
        assertEquals(listOf("l35", "l36", "l37", "l38", "l39"), calls[1].second)
        assertEquals(emptyList<String>(), calls[0].second)
    }

    @Test fun blankAnswersAreLeftOut() = runBlocking {
        val cues = translateLines(listOf(JaLine(0, 1000, "あ"), JaLine(1000, 2000, "こ")), { _, _ -> listOf("가", "") })
        assertEquals(listOf(Cue(0, 1000, "가")), cues)
    }

    @Test fun noLinesNoCalls() = runBlocking {
        var called = false
        assertTrue(translateLines(emptyList(), { _, _ -> called = true; emptyList() }).isEmpty())
        assertFalse(called)
    }

    @Test fun wrongCountFails() {
        assertThrows(IllegalStateException::class.java) {
            runBlocking { translateLines(listOf(JaLine(0, 1, "あ")), { _, _ -> emptyList() }) }
        }
    }
}
