package dev.openstream.subtitles

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    // Seen on the phone: with 40 lines of broken-up speech the model sometimes merges two of them.
    @Test fun aBatchWithTheWrongCountIsTriedAgainInHalves() = runBlocking {
        val sizes = mutableListOf<Int>()
        val done = mutableListOf<Int>()
        val cues = translateLines(
            lines.take(40),
            { l, _ -> sizes += l.size; if (l.size > 10) l.drop(1).map { "x" } else l.map { "ko-$it" } },
            onBatch = { done += it },
        )
        assertEquals(lines.take(40).map { "ko-${it.text}" }, cues.map { it.text })
        assertEquals(listOf(40, 20, 10, 10, 20, 10, 10), sizes)
        assertEquals(listOf(10, 20, 30, 40), done)
    }

    @Test fun aSingleLineAnsweredInPiecesIsJoined() = runBlocking {
        assertEquals(listOf(Cue(0, 1, "가 나")), translateLines(listOf(JaLine(0, 1, "あ")), { _, _ -> listOf("가", "나") }))
        assertTrue(translateLines(listOf(JaLine(0, 1, "あ")), { _, _ -> emptyList() }).isEmpty())
    }
}
