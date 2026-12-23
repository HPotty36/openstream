package dev.openstream.subtitles

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/** Turns a stretch of speech (16 kHz mono, -1..1) into characters with their start times from its beginning. */
interface SpeechEngine : AutoCloseable {
    fun transcribe(samples: FloatArray): List<TimedToken>
}

/**
 * A stretch of speech; [startSample] counts from the first sample the splitter was given. [heard] is false for sound
 * the detector passed over but that is transcribed anyway. The first [leadIn] samples are sound from just before the
 * detected speech, there to be read with it when the speech alone comes out with its start missing.
 */
class SpeechChunk(val startSample: Long, val samples: FloatArray, val heard: Boolean = true, val leadIn: Int = 0)

/** Cuts a stream of sound into stretches of speech. */
interface SpeechSplitter : AutoCloseable {
    fun accept(samples: FloatArray)
    fun flush()
    fun next(): SpeechChunk?
}

/**
 * Kanaria v1.0 through sherpa-onnx; [hotwords] (glossary terms) switch on beam search to favour them.
 * The sound goes in with [padBefore] samples of silence in front and [padAfter] behind. Given a stretch cut tight,
 * a model of this kind drops its last word ("入りま" for 入りました) and, in a stretch of ten seconds, seconds from
 * the middle; with half a second before and a second after it gives them. Token times are in the sound as it was
 * handed in.
 */
class KanariaEngine(
    models: File,
    hotwords: List<String>,
    private val padBefore: Int = SAMPLE_RATE / 2,
    private val padAfter: Int = SAMPLE_RATE,
) : SpeechEngine {
    private val cleanHotwords = hotwords.map { it.replace('/', ' ').replace('\n', ' ').replace('\r', ' ').trim() }
        .filter { it.isNotEmpty() }

    private val recognizer = OfflineRecognizer(
        null,
        OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = File(models, "encoder.q8.onnx").path,
                    decoder = File(models, "decoder.onnx").path,
                    joiner = File(models, "joiner.onnx").path,
                ),
                tokens = File(models, "tokens.txt").path,
                numThreads = 4,
                modelType = "transducer",
                modelingUnit = "cjkchar",
            ),
            decodingMethod = if (cleanHotwords.isEmpty()) "greedy_search" else "modified_beam_search",
            maxActivePaths = 4,
        ),
    )

    override fun transcribe(samples: FloatArray): List<TimedToken> {
        val stream = if (cleanHotwords.isEmpty()) recognizer.createStream() else recognizer.createStream(cleanHotwords.joinToString("/"))
        try {
            val padded = FloatArray(padBefore + samples.size + padAfter)
            samples.copyInto(padded, padBefore)
            stream.acceptWaveform(padded, SAMPLE_RATE)
            recognizer.decode(stream)
            val result = recognizer.getResult(stream)
            val length = samples.size.toDouble() / SAMPLE_RATE
            return result.tokens.zip(result.timestamps.toList()) { text, at ->
                TimedToken(text, (at - padBefore.toDouble() / SAMPLE_RATE).coerceIn(0.0, length))
            }
        } finally {
            stream.release()
        }
    }

    override fun close() = recognizer.release()
}

/** Silero VAD, with stretches of speech kept to at most 8 seconds so subtitle lines stay short. */
class SileroSplitter(model: File) : SpeechSplitter {
    private val vad = Vad(
        null,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = model.path,
                threshold = 0.5f,
                minSilenceDuration = 0.5f,
                minSpeechDuration = 0.25f,
                windowSize = 512,
                maxSpeechDuration = 8f,
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
        ),
    )

    override fun accept(samples: FloatArray) = vad.acceptWaveform(samples)

    override fun flush() = vad.flush()

    override fun next(): SpeechChunk? {
        if (vad.empty()) return null
        val segment = vad.front()
        vad.pop()
        return SpeechChunk(segment.start, segment.samples)
    }

    override fun close() = vad.release()
}

/**
 * Hands out [inner]'s stretches of speech with [preroll] samples of the sound just before each one: the detector
 * notices speech a little late, which cut the first sound off a sentence after a pause. A stretch never reaches back
 * into the one before it. The last [keep] samples are remembered, more than the longest wait for a stretch.
 */
class Preroll(
    private val inner: SpeechSplitter,
    private val preroll: Int = 6400,
    private val keep: Int = 16 * SAMPLE_RATE,
) : SpeechSplitter {
    private val ring = FloatArray(keep)
    private var total = 0L
    private var lastEnd = 0L

    override fun accept(samples: FloatArray) {
        for (sample in samples) ring[(total++ % keep).toInt()] = sample
        inner.accept(samples)
    }

    override fun flush() = inner.flush()

    override fun next(): SpeechChunk? {
        val chunk = inner.next() ?: return null
        val from = maxOf(chunk.startSample - preroll, lastEnd, total - keep, 0L)
        lastEnd = chunk.startSample + chunk.samples.size
        if (from >= chunk.startSample) return chunk
        val before = FloatArray((chunk.startSample - from).toInt()) { ring[((from + it) % keep).toInt()] }
        return SpeechChunk(from, before + chunk.samples, chunk.heard, leadIn = if (chunk.leadIn > 0) before.size + chunk.leadIn else 0)
    }

    override fun close() = inner.close()
}

/**
 * Hands out [inner]'s stretches of speech and, between them, the sound [inner] passed over: over a cheering crowd the
 * detector misses a commentator the recogniser still understands, best in long pieces. A gap of at least [minGap]
 * samples goes out whole, up to the stretch, in pieces of at most [maxPiece], each cut where the sound is quietest:
 * cut anywhere else, a word at the cut was misheard. Each stretch also carries up to [minGap] samples of the sound
 * before it as [SpeechChunk.leadIn], from where that is quietest and never reaching into the stretch before; for a
 * long gap that sound went out with the gap too. Sound more than [lag] samples old that no stretch has claimed goes
 * out without waiting for one, so a long silence needs no more memory.
 */
class GapFill(
    private val inner: SpeechSplitter,
    private val minGap: Int = SAMPLE_RATE,
    private val maxPiece: Int = 20 * SAMPLE_RATE,
    private val lag: Int = 30 * SAMPLE_RATE,
) : SpeechSplitter {
    private val block = SAMPLE_RATE
    private val minPiece = SAMPLE_RATE / 4
    private val keep = lag + maxPiece + block + minGap
    private val ring = FloatArray(keep)
    private var total = 0L
    private var lastEnd = 0L
    private var lastStretchEnd = 0L
    private val ready = ArrayDeque<SpeechChunk>()

    // Taken in blocks, so the sound from lastEnd on is still in the ring however much arrives at once.
    override fun accept(samples: FloatArray) {
        var from = 0
        while (from < samples.size) {
            val part = if (from == 0 && samples.size <= block) samples else samples.copyOfRange(from, minOf(from + block, samples.size))
            for (sample in part) ring[(total++ % keep).toInt()] = sample
            inner.accept(part)
            pull()
            while (total - lag - lastEnd >= maxPiece) piece(total - lag)
            from += part.size
        }
    }

    override fun flush() {
        inner.flush()
        pull()
        if (total - lastEnd >= minGap) gap(total)
    }

    override fun next(): SpeechChunk? = ready.removeFirstOrNull()

    override fun close() = inner.close()

    private fun pull() {
        while (true) {
            val chunk = inner.next() ?: return
            val end = chunk.startSample + chunk.samples.size
            if (end <= lastEnd) continue
            val start = maxOf(chunk.startSample, lastEnd)
            if (start - lastEnd >= minGap) gap(start)
            val from = quietest(maxOf(start - minGap, lastStretchEnd, total - keep, 0L), start)
            val before = FloatArray((start - from).toInt()) { ring[((from + it) % keep).toInt()] }
            val speech = chunk.samples.copyOfRange((start - chunk.startSample).toInt(), chunk.samples.size)
            ready += SpeechChunk(from, before + speech, chunk.heard, leadIn = before.size)
            lastEnd = end
            lastStretchEnd = end
        }
    }

    private fun gap(until: Long) {
        while (lastEnd < until) piece(until)
    }

    /**
     * Hands out the sound from lastEnd up to [until], or up to the quietest point near [maxPiece] if that is further.
     * What would be left is never a scrap: the recogniser fails on a few samples.
     */
    private fun piece(until: Long) {
        val from = lastEnd
        var to = if (until - from <= maxPiece) until else quietest(maxOf(from + maxPiece / 2, from + maxPiece - 2 * SAMPLE_RATE), from + maxPiece)
        if (until - to < minPiece) to = until
        ready += SpeechChunk(from, FloatArray((to - from).toInt()) { ring[((from + it) % keep).toInt()] }, heard = false)
        lastEnd = to
    }

    /** The middle of the quietest 20 ms between [from] and [to]. */
    private fun quietest(from: Long, to: Long): Long {
        val frame = SAMPLE_RATE / 50
        var best = to
        var least = Double.MAX_VALUE
        var at = from
        while (at + frame <= to) {
            var energy = 0.0
            for (i in 0 until frame) {
                val sample = ring[((at + i) % keep).toInt()].toDouble()
                energy += sample * sample
            }
            if (energy < least) {
                least = energy
                best = at + frame / 2
            }
            at += frame
        }
        return best
    }
}
