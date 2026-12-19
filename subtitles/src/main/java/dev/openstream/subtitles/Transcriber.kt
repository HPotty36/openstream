package dev.openstream.subtitles

import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val WINDOW = 512
private const val MIN_UNHEARD_CHARS = 3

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

    // Sound too short to hold a word gives nothing: the recogniser fails on it.
    fun read(samples: FloatArray, fromSec: Double): List<TimedToken> =
        if (samples.size < SAMPLE_RATE / 5) emptyList() else engine.transcribe(samples).map { TimedToken(it.text, fromSec + it.startSec) }

    // The recogniser sometimes skips the first seconds of a stretch, and sometimes the sound before it brings them
    // back; it sometimes loses words with that sound too. A stretch is read on its own, and again with the sound
    // before it only when nothing came in its first second; the reading that heard more in the stretch itself is kept.
    fun take(chunk: SpeechChunk) {
        val start = base + chunk.startSample
        val end = start + chunk.samples.size
        val startSec = (start + chunk.leadIn).toDouble() / SAMPLE_RATE
        val endSec = end.toDouble() / SAMPLE_RATE
        var tokens = read(chunk.samples.copyOfRange(chunk.leadIn, chunk.samples.size), startSec)
        if (chunk.leadIn > 0 && (tokens.size < 2 || tokens[1].startSec - startSec > 1.0)) {
            val withLeadIn = read(chunk.samples, start.toDouble() / SAMPLE_RATE)
            val heard = { reading: List<TimedToken> -> reading.filter { it.startSec >= startSec }.sumOf { it.text.length } }
            if (heard(withLeadIn) > heard(tokens)) {
                tokens = withLeadIn
                // The lead-in may be the end of a gap read just before: this reading replaces what was heard there.
                val leadInMs = start * 1000 / SAMPLE_RATE
                state = state.copy(lines = state.lines.filter { it.startMs < leadInMs })
            }
        }
        val text = tokens.joinToString("") { it.text }
        // Over noise with no speech in it the recogniser still gives a sound or two ("あ", "うん"): not words.
        val scrap = !chunk.heard && text.count { !it.isWhitespace() } < MIN_UNHEARD_CHARS
        state = state.copy(
            doneSamples = end,
            lines = if (scrap) state.lines else state.lines + splitLines(tokens, endSec),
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
