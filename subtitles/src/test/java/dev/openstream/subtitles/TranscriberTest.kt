package dev.openstream.subtitles

import java.io.File
import kotlin.io.path.createTempFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hands out one chunk for every [chunkSec] seconds of sound it was given. */
class FakeSplitter(chunkSec: Int = 2, private val heard: Boolean = true) : SpeechSplitter {
    private val size = chunkSec * SAMPLE_RATE
    private var taken = 0L
    private var given = 0L
    private val ready = ArrayDeque<SpeechChunk>()
    override fun accept(samples: FloatArray) {
        taken += samples.size
        while (taken - given >= size) { ready += SpeechChunk(given, FloatArray(size), heard); given += size }
    }
    override fun flush() { if (taken > given) { ready += SpeechChunk(given, FloatArray((taken - given).toInt()), heard); given = taken } }
    override fun next(): SpeechChunk? = ready.removeFirstOrNull()
    override fun close() {}
}

class FakeEngine(private val tokens: List<TimedToken> = listOf(TimedToken("高", 0.1), TimedToken("橋", 0.2), TimedToken("が", 0.3))) : SpeechEngine {
    override fun transcribe(samples: FloatArray) = tokens
    override fun close() {}
}

fun pcm(seconds: Int): File = createTempFile().toFile().apply { writeBytes(ByteArray(seconds * SAMPLE_RATE * 2)) }

class TranscriberTest {
    @Test fun linesAreInFileTime() = runBlocking {
        val t = transcribe(pcm(6), Transcript(), FakeEngine(), FakeSplitter(), {}, {})
        assertTrue(t.complete)
        assertEquals(listOf(100L, 2100L, 4100L), t.lines.map { it.startMs })
    }

    @Test fun resumesFromCheckpoint() = runBlocking {
        val first = Transcript(doneSamples = 64000, lines = listOf(JaLine(100, 1100, "高橋が"), JaLine(2100, 3100, "高橋が")))
        val t = transcribe(pcm(6), first, FakeEngine(), FakeSplitter(), {}, {})
        assertEquals(listOf(100L, 2100L, 4100L), t.lines.map { it.startMs })
    }

    @Test fun checkpointsEveryChunk() = runBlocking {
        val seen = mutableListOf<Long>()
        transcribe(pcm(6), Transcript(), FakeEngine(), FakeSplitter(), { seen += it.doneSamples }, {})
        assertEquals(listOf(32000L, 64000L, 96000L, 96000L), seen)
    }

    @Test fun noSpeechMakesEmptyTranscript() = runBlocking {
        val t = transcribe(pcm(6), Transcript(), FakeEngine(emptyList()), FakeSplitter(), {}, {})
        assertTrue(t.complete)
        assertTrue(t.lines.isEmpty())
    }

    @Test fun longChunkWithLittleTextIsMissed() = runBlocking {
        val engine = FakeEngine(listOf(TimedToken("こ", 0.1), TimedToken("れ", 0.2)))
        val t = transcribe(pcm(12), Transcript(), engine, FakeSplitter(chunkSec = 6), {}, {})
        assertEquals(listOf(MissedSpan(0, 6000), MissedSpan(6000, 12000)), t.missed)
    }

    // Sound the detector passed over (crowd noise, music) is still transcribed; that it holds little text is expected.
    @Test fun soundWithoutDetectedSpeechIsNeverMissed() = runBlocking {
        val engine = FakeEngine(listOf(TimedToken("う", 0.1), TimedToken("ん", 0.2)))
        val t = transcribe(pcm(12), Transcript(), engine, FakeSplitter(chunkSec = 6, heard = false), {}, {})
        assertTrue(t.missed.isEmpty())
    }

    // Seen on the phone: over crowd noise with no speech in it the recogniser still gives "あ", "うん", "あれ", which
    // came out as subtitles of their own ("아," "응,") or in front of the next line.
    @Test fun aScrapHeardWhereNoSpeechWasDetectedIsLeftOut() = runBlocking {
        val engine = FakeEngine(listOf(TimedToken("う", 0.0), TimedToken("ん", 1.9)))
        val t = transcribe(pcm(6), Transcript(), engine, FakeSplitter(heard = false), {}, {})
        assertTrue(t.lines.isEmpty())
    }

    @Test fun wordsHeardWhereNoSpeechWasDetectedAreKept() = runBlocking {
        val engine = FakeEngine(listOf(TimedToken("打", 0.1), TimedToken("ち", 0.2), TimedToken("返", 0.3), TimedToken("し", 0.4), TimedToken("た", 0.5)))
        val t = transcribe(pcm(2), Transcript(), engine, FakeSplitter(heard = false), {}, {})
        assertEquals(listOf("打ち返した"), t.lines.map { it.text })
    }

    // The recogniser fails on a few samples ("Invalid input shape"), and that failed the whole job.
    @Test fun soundTooShortToRecogniseGivesNoText() = runBlocking {
        val tiny = object : SpeechSplitter {
            private var ready: SpeechChunk? = null
            override fun accept(samples: FloatArray) {}
            override fun flush() { ready = SpeechChunk(0, FloatArray(100)) }
            override fun next() = ready.also { ready = null }
            override fun close() {}
        }
        val picky = object : SpeechEngine {
            override fun transcribe(samples: FloatArray): List<TimedToken> {
                check(samples.size >= SAMPLE_RATE / 10) { "Invalid input shape" }
                return listOf(TimedToken("あ", 0.0))
            }
            override fun close() {}
        }
        val t = transcribe(pcm(1), Transcript(), picky, tiny, {}, {})
        assertTrue(t.complete)
        assertTrue(t.lines.isEmpty())
    }

    /** Hands out one stretch of [seconds], the first [leadIn] samples of it sound from before the detected speech. */
    private fun oneStretch(seconds: Int, leadIn: Int) = object : SpeechSplitter {
        private var ready: SpeechChunk? = null
        override fun accept(samples: FloatArray) {}
        override fun flush() { ready = SpeechChunk(0, FloatArray(seconds * SAMPLE_RATE), leadIn = leadIn) }
        override fun next() = ready.also { ready = null }
        override fun close() {}
    }

    /** Answers with [alone] for the stretch on its own and [withLeadIn] for it with the sound before it. */
    private class TwoReadings(val aloneSize: Int, val alone: List<TimedToken>, val withLeadIn: List<TimedToken>) : SpeechEngine {
        val calls = mutableListOf<Int>()
        override fun transcribe(samples: FloatArray): List<TimedToken> {
            calls += samples.size
            return if (samples.size == aloneSize) alone else withLeadIn
        }
        override fun close() {}
    }

    private fun toks(text: String, from: Double, step: Double = 0.1) = text.mapIndexed { i, c -> TimedToken("$c", from + i * step) }

    // Seen on the phone: read alone, a stretch over crowd noise lost its first seconds (only "センターの前に落ちました",
    // starting late); read with the second before it, it came out whole. Other stretches lost words that way.
    @Test fun aStretchThatStartsLateIsReadAgainWithTheSoundBeforeIt() = runBlocking {
        val engine = TwoReadings(2 * SAMPLE_RATE, toks("セ", 0.0) + toks("ンターの前に落ちました", 1.6), toks("スチュワートの当たりですがセンターの前に落ちました", 0.5))
        val t = transcribe(pcm(3), Transcript(), engine, oneStretch(3, SAMPLE_RATE), {}, {})
        assertEquals(listOf(2 * SAMPLE_RATE, 3 * SAMPLE_RATE), engine.calls)
        assertEquals("スチュワートの当たりですがセンターの前に落ちました", t.lines.joinToString("") { it.text })
        assertEquals(500L, t.lines.first().startMs)
    }

    @Test fun aStretchThatStartsRightIsReadOnce() = runBlocking {
        val engine = TwoReadings(2 * SAMPLE_RATE, toks("高橋が打った", 0.1), toks("x", 0.0))
        val t = transcribe(pcm(3), Transcript(), engine, oneStretch(3, SAMPLE_RATE), {}, {})
        assertEquals(listOf(2 * SAMPLE_RATE), engine.calls)
        assertEquals("高橋が打った", t.lines.single().text)
        assertEquals(1100L, t.lines.single().startMs)
    }

    // Seen on the phone: read with the sound before it, "フェアですワンバウンドして…" lost フェアです.
    @Test fun theReadingThatHeardMoreIsKept() = runBlocking {
        val engine = TwoReadings(2 * SAMPLE_RATE, toks("フ", 0.0) + toks("ェアですワンバウンド", 1.4), toks("ワンバウンド", 1.5))
        val t = transcribe(pcm(3), Transcript(), engine, oneStretch(3, SAMPLE_RATE), {}, {})
        assertEquals(2, engine.calls.size)
        assertEquals("フェアですワンバウンド", t.lines.joinToString("") { it.text })
    }

    // Seen on the phone: the reading with the sound before it won only by what it heard there, misheard: "五点目が" came
    // out as "同点" (a tie) in front of the same "入りました". Only what each heard in the stretch itself counts.
    @Test fun whatWasHeardBeforeTheStretchDoesNotCount() = runBlocking {
        val engine = TwoReadings(2 * SAMPLE_RATE, toks("入", 0.0) + toks("りました", 1.2), toks("同点", 0.2) + toks("入りました", 1.0))
        val t = transcribe(pcm(3), Transcript(), engine, oneStretch(3, SAMPLE_RATE), {}, {})
        assertEquals(2, engine.calls.size)
        assertEquals("入りました", t.lines.joinToString("") { it.text })
    }

    // A lead-in reaches back over the end of the gap before it; when the reading with it is kept, it replaces what the
    // gap's own reading heard there, so nothing is said twice.
    @Test fun aReadingWithTheLeadInReplacesTheGapsEnd() = runBlocking {
        val splitter = object : SpeechSplitter {
            private val ready = ArrayDeque<SpeechChunk>()
            override fun accept(samples: FloatArray) {}
            override fun flush() {
                ready += SpeechChunk(0, FloatArray(40_000), heard = false)
                ready += SpeechChunk(24_000, FloatArray(48_000), leadIn = 16_000)
            }
            override fun next() = ready.removeFirstOrNull()
            override fun close() {}
        }
        val engine = object : SpeechEngine {
            override fun transcribe(samples: FloatArray) = when (samples.size) {
                40_000 -> toks("ここで", 1.7)
                32_000 -> toks("セ", 0.0) + toks("ンター", 1.5)
                else -> toks("ここでピッチャーの金丸にセンターの前", 0.2)
            }
            override fun close() {}
        }
        val t = transcribe(pcm(5), Transcript(), engine, splitter, {}, {})
        assertEquals("ここでピッチャーの金丸にセンターの前", t.lines.joinToString("") { it.text })
    }

    // Seen on the phone: a word said right where the sound before a stretch ends and the stretch begins was heard in
    // both, and "それでは" came up twice.
    @Test fun aWordHeardOnBothSidesOfACutIsSaidOnce() = runBlocking {
        val splitter = object : SpeechSplitter {
            private val ready = ArrayDeque<SpeechChunk>()
            override fun accept(samples: FloatArray) {}
            override fun flush() {
                ready += SpeechChunk(0, FloatArray(64_000), heard = false)
                ready += SpeechChunk(64_000, FloatArray(64_000))
            }
            override fun next() = ready.removeFirstOrNull()
            override fun close() {}
        }
        var call = 0
        val engine = object : SpeechEngine {
            override fun transcribe(samples: FloatArray) = if (call++ == 0) toks("ここでそれでは", 3.0) else toks("それでは両チームの", 0.0)
            override fun close() {}
        }
        val t = transcribe(pcm(8), Transcript(), engine, splitter, {}, {})
        assertEquals("ここでそれでは両チームの", t.lines.joinToString("") { it.text })
    }

    @Test fun theSameWordSaidAgainAfterAPauseStays() = runBlocking {
        val engine = FakeEngine(toks("ストライク", 0.1))
        val t = transcribe(pcm(4), Transcript(), engine, FakeSplitter(), {}, {})
        assertEquals(listOf("ストライク", "ストライク"), t.lines.map { it.text })
    }

    @Test fun jsonRoundTrip() {
        val t = Transcript(5, true, listOf(JaLine(1, 2, "\"高\"")), listOf(MissedSpan(3, 4)))
        assertEquals(t, transcriptOf(t.toJson()))
    }
}
