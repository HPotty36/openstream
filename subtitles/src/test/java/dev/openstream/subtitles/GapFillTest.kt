package dev.openstream.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GapFillTest {
    private fun drain(s: SpeechSplitter) = generateSequence { s.next() }.toList()

    /** Each piece starts where the one before it ended; a lead-in may reach back over sound already handed out. */
    private fun assertContiguous(chunks: List<SpeechChunk>) =
        assertEquals(chunks.drop(1).map { it.startSample + it.leadIn }, chunks.dropLast(1).map { it.startSample + it.samples.size })

    // Seen on the phone: over a cheering crowd the detector heard nothing for 13.8 s while the commentator went on,
    // and the recogniser understood him when it was given that sound on its own.
    @Test fun handsOutTheSoundBetweenStretches() {
        val s = GapFill(FixedSplitter(listOf(40_000L..59_999L)), minGap = 16_000, maxPiece = 96_000)
        s.accept(ramp(100_000))
        s.flush()
        val chunks = drain(s)
        assertContiguous(chunks)
        assertEquals(listOf(false, true, false), chunks.map { it.heard })
        assertEquals(listOf(0L, 100_000L), listOf(chunks.first().startSample, chunks.last().startSample + chunks.last().samples.size))
        assertTrue(chunks.all { it.samples.first() == it.startSample.toFloat() })
    }

    // The recogniser sometimes skips the start of a stretch, and the sound just before it can bring that back; the
    // stretch carries up to [minGap] of it, from where it is quietest, marked so it can be read with or without it.
    // Seen on the phone: cutting the gap there instead cut "五点目が" in half, which came out as "同点"; so the gap
    // still goes out whole, up to the stretch.
    @Test fun aStretchCarriesTheQuietestSecondBeforeIt() {
        val sound = ramp(60_000).also { it.fill(0f, 32_000, 32_400) }
        val s = GapFill(FixedSplitter(listOf(40_000L..59_999L)), minGap = 16_000, maxPiece = 96_000)
        s.accept(sound)
        s.flush()
        val chunks = drain(s)
        assertEquals(listOf(0L, 32_160L), chunks.map { it.startSample })
        assertEquals(listOf(0, 7_840), chunks.map { it.leadIn })
        assertEquals(40_000, chunks[0].samples.size)
        assertEquals(40_000f, chunks[1].samples[chunks[1].leadIn])
        assertEquals(60_000L, chunks[1].startSample + chunks[1].samples.size)
    }

    // Seen on the phone: a piece a few samples long made the recogniser fail the whole job ("Invalid input shape").
    @Test fun neverHandsOutAScrapOfSound() {
        val s = GapFill(FixedSplitter(listOf(0L..9_999L, 26_200L..39_999L)), minGap = 16_000, maxPiece = 96_000)
        s.accept(ramp(40_000))
        s.flush()
        val chunks = drain(s)
        assertContiguous(chunks)
        assertTrue(chunks.map { it.samples.size }.toString(), chunks.all { it.samples.size >= SAMPLE_RATE / 4 })

        val sound = FloatArray(96_100) { if (it >= 95_680) 0f else if (it % 2 == 0) 0.5f else -0.5f }
        val t = GapFill(FixedSplitter(emptyList()), minGap = 16_000, maxPiece = 96_000)
        t.accept(sound)
        t.flush()
        assertEquals(listOf(96_100), drain(t).map { it.samples.size })
    }

    @Test fun aShortGapGoesWithTheStretchAfterIt() {
        val s = GapFill(FixedSplitter(listOf(0L..39_999L, 48_000L..79_999L)), minGap = 16_000, maxPiece = 96_000)
        s.accept(ramp(80_000))
        s.flush()
        val chunks = drain(s)
        assertEquals(listOf(0L, 40_160L), chunks.map { it.startSample })
        assertEquals(listOf(0, 7_840), chunks.map { it.leadIn })
        assertEquals(listOf(true, true), chunks.map { it.heard })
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
