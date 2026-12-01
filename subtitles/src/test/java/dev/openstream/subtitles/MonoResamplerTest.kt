package dev.openstream.subtitles

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

class MonoResamplerTest {
    @Test fun stereo48kToMono16k() {
        val r = MonoResampler(48000, 2)
        val input = ShortArray(48000 * 2) { i -> (10000 * sin(2 * PI * 1000 * (i / 2) / 48000.0)).toInt().toShort() }
        val out = r.process(input) + r.finish()
        assertEquals(16000.0, out.size.toDouble(), 160.0)
        assertEquals(10000.0, out.drop(1000).take(14000).maxOf { abs(it.toInt()) }.toDouble(), 1500.0)
    }

    @Test fun mono16kPassesThrough() {
        val r = MonoResampler(16000, 1)
        assertEquals(16000.0, (r.process(ShortArray(16000) { 100 }) + r.finish()).size.toDouble(), 32.0)
    }
}
