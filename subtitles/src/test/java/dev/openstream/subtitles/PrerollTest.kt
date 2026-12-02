package dev.openstream.subtitles

import org.junit.Assert.assertEquals
import org.junit.Test

/** Hands out the stretches it is told to (inclusive sample ranges), cut from the sound it was given. */
class FixedSplitter(private val stretches: List<LongRange>) : SpeechSplitter {
    private val audio = mutableListOf<Float>()
    private val ready = ArrayDeque<SpeechChunk>()
    private var next = 0
    override fun accept(samples: FloatArray) {
        audio += samples.toList()
        while (next < stretches.size && stretches[next].last < audio.size) {
            val r = stretches[next++]
            ready += SpeechChunk(r.first, audio.subList(r.first.toInt(), r.last.toInt() + 1).toFloatArray())
        }
    }
    override fun flush() {}
    override fun next() = ready.removeFirstOrNull()
    override fun close() {}
}

/** Sample i is i, so a sample shows where it came from. */
fun ramp(n: Int, from: Int = 0) = FloatArray(n) { (from + it).toFloat() }

class PrerollTest {

    // Seen on the phone: the first sound of a sentence after a pause was lost (セカンド came out as カンド).
    @Test fun eachStretchStartsALittleEarlier() {
        val s = Preroll(FixedSplitter(listOf(10_000L..12_000L)), preroll = 6400)
        s.accept(ramp(20_000))
        val c = s.next()!!
        assertEquals(3600L, c.startSample)
        assertEquals(3600f, c.samples.first())
        assertEquals(12_000f, c.samples.last())
        assertEquals(12_000 - 3600 + 1, c.samples.size)
    }

    @Test fun neverReachesBackIntoTheStretchBefore() {
        val s = Preroll(FixedSplitter(listOf(1000L..5000L, 7000L..9000L)), preroll = 6400)
        s.accept(ramp(10_000))
        assertEquals(0L, s.next()!!.startSample)
        val second = s.next()!!
        assertEquals(5001L, second.startSample)
        assertEquals(5001f, second.samples.first())
    }

    @Test fun keepsOnlyRecentSound() {
        val s = Preroll(FixedSplitter(listOf(100_000L..101_000L)), preroll = 6400, keep = 20_000)
        repeat(11) { s.accept(ramp(10_000)) }
        val c = s.next()!!
        assertEquals(93_600L, c.startSample)
        assertEquals(3600f, c.samples.first())
        assertEquals(101_000 - 93_600 + 1, c.samples.size)
    }
}
