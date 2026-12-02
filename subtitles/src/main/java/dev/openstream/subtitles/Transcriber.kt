package dev.openstream.subtitles

import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val WINDOW = 512

/**
 * Transcribes a 16 kHz mono 16-bit PCM file from where [previous] stopped. After every stretch of speech the
 * transcript so far goes to [checkpoint], so a restart goes on from there; the splitter re-reads anything it had
 * taken in but not yet handed out.
 */
suspend fun transcribe(
    pcm: File,
    previous: Transcript,
    engine: SpeechEngine,
    splitter: SpeechSplitter,
    checkpoint: (Transcript) -> Unit,
    progress: (Float) -> Unit,
): Transcript = withContext(Dispatchers.IO) {
    val totalSamples = pcm.length() / 2
    val base = previous.doneSamples.coerceAtMost(totalSamples)
    var state = previous.copy(complete = false)

    fun take(chunk: SpeechChunk) {
        val start = base + chunk.startSample
        val end = start + chunk.samples.size
        val startSec = start.toDouble() / SAMPLE_RATE
        val endSec = end.toDouble() / SAMPLE_RATE
        val tokens = engine.transcribe(chunk.samples).map { TimedToken(it.text, startSec + it.startSec) }
        val text = tokens.joinToString("") { it.text }
        state = state.copy(
            doneSamples = end,
            lines = state.lines + splitLines(tokens, endSec),
            missed = if (chunk.heard && isMissed(endSec - startSec, text)) state.missed + MissedSpan(start * 1000 / SAMPLE_RATE, end * 1000 / SAMPLE_RATE) else state.missed,
        )
        checkpoint(state)
    }

    RandomAccessFile(pcm, "r").use { file ->
        file.seek(base * 2)
        val bytes = ByteArray(WINDOW * 2)
        var read = base
        while (true) {
            ensureActive()
            val n = file.read(bytes)
            if (n <= 0) break
            val samples = FloatArray(n / 2) { i ->
                ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() / 32768f
            }
            splitter.accept(samples)
            read += samples.size
            while (true) take(splitter.next() ?: break)
            progress(if (totalSamples == 0L) 1f else read.toFloat() / totalSamples)
        }
    }
    splitter.flush()
    while (true) take(splitter.next() ?: break)
    state = state.copy(doneSamples = totalSamples, complete = true, lines = dropFragments(state.lines))
    checkpoint(state)
    progress(1f)
    state
}
