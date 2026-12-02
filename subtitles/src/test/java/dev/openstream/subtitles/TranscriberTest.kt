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

    @Test fun jsonRoundTrip() {
        val t = Transcript(5, true, listOf(JaLine(1, 2, "\"高\"")), listOf(MissedSpan(3, 4)))
        assertEquals(t, transcriptOf(t.toJson()))
    }
}
