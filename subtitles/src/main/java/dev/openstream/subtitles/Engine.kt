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

/** A stretch of speech; [startSample] counts from the first sample the splitter was given. */
class SpeechChunk(val startSample: Long, val samples: FloatArray)

/** Cuts a stream of sound into stretches of speech. */
interface SpeechSplitter : AutoCloseable {
    fun accept(samples: FloatArray)
    fun flush()
    fun next(): SpeechChunk?
}

/** ReazonSpeech k2 v2 through sherpa-onnx; [hotwords] (glossary terms) switch on beam search to favour them. */
class ReazonSpeechEngine(models: File, private val hotwords: List<String>) : SpeechEngine {
    private val recognizer = OfflineRecognizer(
        null,
        OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = File(models, "encoder-epoch-99-avg-1.int8.onnx").path,
                    decoder = File(models, "decoder-epoch-99-avg-1.int8.onnx").path,
                    joiner = File(models, "joiner-epoch-99-avg-1.int8.onnx").path,
                ),
                tokens = File(models, "tokens.txt").path,
                numThreads = 4,
                modelType = "transducer",
                modelingUnit = "cjkchar",
            ),
            decodingMethod = if (hotwords.isEmpty()) "greedy_search" else "modified_beam_search",
            maxActivePaths = 4,
        ),
    )

    override fun transcribe(samples: FloatArray): List<TimedToken> {
        val stream = if (hotwords.isEmpty()) recognizer.createStream() else recognizer.createStream(hotwords.joinToString("/"))
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            val result = recognizer.getResult(stream)
            return result.tokens.zip(result.timestamps.toList()) { text, at -> TimedToken(text, at.toDouble()) }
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
