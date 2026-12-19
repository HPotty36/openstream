package dev.openstream.subtitles

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs the real recogniser over a sound file on this computer, the way the phone does. Off unless Gradle is given
 * -PsubsLive=<folder>: the folder holds the model files in models/ and 16 kHz mono 16-bit sound in <name>.pcm;
 * the transcript goes beside it as <name>.<tag>.json. sherpa-onnx's JNI library for this computer has to be on
 * java.library.path (-PsubsJni=<folder>).
 */
class LiveTranscribeTest {
    @Test fun transcribesAFile() = runBlocking {
        val dir = System.getProperty("subsLive").orEmpty()
        assumeTrue(dir.isNotEmpty())
        val name = System.getProperty("subsName") ?: "m"
        val tag = System.getProperty("subsTag") ?: "out"
        val models = File(dir, System.getProperty("subsModels") ?: "kmodels")
        // Windows keeps an older onnxruntime.dll of its own; the one sherpa-onnx came with has to be loaded first.
        System.getProperty("subsJni")?.let { jni ->
            listOf("onnxruntime.dll", "sherpa-onnx-jni.dll").map { File(jni, it) }.filter { it.exists() }.forEach { System.load(it.absolutePath) }
        }
        val started = System.nanoTime()
        // Every stretch the splitter hands out and every reading of the recogniser, for looking into a bad line.
        val log = StringBuilder()
        // SUBS_HOT=word,word in the environment reads with those as glossary terms, the way a job with a glossary does.
        val hotwords = System.getenv("SUBS_HOT").orEmpty().split(',').filter { it.isNotBlank() }
        val transcript = KanariaEngine(models, hotwords).use { real ->
            val engine = object : SpeechEngine by real {
                override fun transcribe(samples: FloatArray): List<TimedToken> = real.transcribe(samples).also { tokens ->
                    log.append("  read %.2fs: ".format(samples.size / SAMPLE_RATE.toDouble()))
                    tokens.forEach { log.append("%s@%.2f ".format(it.text, it.startSec)) }
                    log.append('\n')
                }
            }
            GapFill(Preroll(SileroSplitter(File(models, "silero_vad.onnx")))).use { inner ->
                val splitter = object : SpeechSplitter by inner {
                    override fun next(): SpeechChunk? = inner.next()?.also {
                        log.append("chunk %.2f-%.2f heard=%s leadIn=%.2f\n".format(
                            it.startSample / SAMPLE_RATE.toDouble(), (it.startSample + it.samples.size) / SAMPLE_RATE.toDouble(), it.heard, it.leadIn / SAMPLE_RATE.toDouble(),
                        ))
                    }
                }
                transcribe(File(dir, "$name.pcm"), Transcript(), engine, splitter, {}, {})
            }
        }
        File(dir, "$name.$tag.json").writeText(transcript.toJson())
        File(dir, "$name.$tag.log").writeText(log.toString())
        println("LIVE lines=${transcript.lines.size} missed=${transcript.missed.size} seconds=${(System.nanoTime() - started) / 1_000_000_000}")
    }
}
