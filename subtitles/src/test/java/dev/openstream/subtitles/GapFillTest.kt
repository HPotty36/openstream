package dev.openstream.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GapFillTest {
    private fun drain(s: SpeechSplitter) = generateSequence { s.next() }.toList()

    private fun assertContiguous(chunks: List<SpeechChunk>) =
        assertEquals(chunks.drop(1).map { it.startSample }, chunks.dropLast(1).map { it.startSample + it.samples.size })

    // Seen on the phone: over a cheering crowd the detector heard nothing for 13.8 s while the commentator went on,
    // and the recogniser understood him when it was given that sound.
    @Test fun handsOutTheSoundBetweenStretches() {
        val s = GapFill(FixedSplitter(listOf(20_000L..39_999L, 60_000L..79_999L)), minGap = 16_000, maxPiece = 96_000)
        s.accept(ramp(100_000))
        s.flush()
        val chunks = drain(s)
        assertEquals(listOf(0L, 20_000L, 40_000L, 60_000L, 80_000L), chunks.map { it.startSample })
        assertEquals(listOf(false, true, false, true, false), chunks.map { it.heard })
        assertTrue(chunks.all { it.samples.size == 20_000 && it.samples.first() == it.startSample.toFloat() })
    }

    @Test fun leavesOutShortGaps() {
        val s = GapFill(FixedSplitter(listOf(20_000L..39_999L, 48_000L..79_999L)), minGap = 16_000, maxPiece = 96_000)
        s.accept(ramp(80_000))
        s.flush()
        assertEquals(listOf(0L, 20_000L, 48_000L), drain(s).map { it.startSample })
    }

    @Test fun cutsALongGapWhereItIsQuietest() {
        val sound = FloatArray(200_000) { if (it in 80_000 until 81_000) 0f else if (it % 2 == 0) 0.5f else -0.5f }
        val s = GapFill(FixedSplitter(emptyList()), minGap = 16_000, maxPiece = 96_000)
        s.accept(sound)
        s.flush()
        val chunks = drain(s)
        val firstEnd = chunks[0].startSample + chunks[0].samples.size
        assertTrue("cut at $firstEnd", firstEnd in 80_000L..81_000L)
        assertTrue(chunks.all { it.samples.size <= 96_000 })
        assertFalse(chunks.any { it.heard })
        assertContiguous(chunks)
        assertEquals(200_000L, chunks.last().startSample + chunks.last().samples.size)
    }

    @Test fun aLongSilenceIsHandedOutWithoutWaitingForSpeech() {
        val s = GapFill(FixedSplitter(emptyList()), minGap = 16_000, maxPiece = 16_000, lag = 32_000)
        repeat(100) { s.accept(ramp(16_000, from = it * 16_000)) }
        val chunks = drain(s)
        val end = chunks.last().startSample + chunks.last().samples.size
        assertTrue("handed out up to $end", end >= 1_600_000L - 32_000 - 16_000)
        assertContiguous(chunks)
        assertTrue(chunks.all { it.samples.first() == it.startSample.toFloat() })
        assertTrue(chunks.all { it.samples.last() == (it.startSample + it.samples.size - 1).toFloat() })
    }

    // The detector reports a stretch only once it ends, which can be after the sound before it went out as a gap.
    @Test fun aStretchNeverRepeatsSoundAlreadyHandedOut() {
        val s = GapFill(FixedSplitter(listOf(30_000L..79_999L)), minGap = 16_000, maxPiece = 16_000, lag = 16_000)
        for (at in 0 until 100_000 step 500) s.accept(ramp(500, from = at))
        s.flush()
        val chunks = drain(s)
        assertContiguous(chunks)
        val stretch = chunks.single { it.heard }
        assertEquals(stretch.startSample.toFloat(), stretch.samples.first())
        assertEquals(79_999f, stretch.samples.last())
        assertEquals(100_000L, chunks.last().startSample + chunks.last().samples.size)
    }
}
