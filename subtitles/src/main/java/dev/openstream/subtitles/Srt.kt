package dev.openstream.subtitles

import java.util.Locale

private val BLANK_LINES = Regex("\n{2,}")

/** One subtitle on screen from [startMs] to [endMs]. */
data class Cue(val startMs: Long, val endMs: Long, val text: String)

// Players that know the tag put the cue at the top of the picture, clear of the speech at the bottom.
private const val AT_TOP = "{\\an8}"

/**
 * The cues as a SubRip file; blank ones are left out and the rest numbered from 1. The [top] ones, text that was
 * on screen, go in among the speech by time and are marked to show at the top.
 */
fun writeSrt(cues: List<Cue>, top: List<Cue> = emptyList()): String =
    (cues.map { it to "" } + top.map { it to AT_TOP }).filter { it.first.text.isNotBlank() }
        .sortedBy { it.first.startMs }
        .mapIndexed { i, (cue, mark) ->
            val body = cue.text.trim().replace("\r\n", "\n").replace('\r', '\n').replace(BLANK_LINES, "\n")
            "${i + 1}\n${srtTime(cue.startMs)} --> ${srtTime(cue.endMs)}\n$mark$body\n"
        }
        .joinToString("\n")

private const val READ_CHARS_PER_SECOND = 12
private const val SHORTEST_MS = 1200L
private const val LONGEST_HOLD_MS = 2000L

/**
 * A cue's times are when its line is said, and a short line said fast is gone before it is read. Each cue stays up
 * long enough to read (half a second to find it, then [READ_CHARS_PER_SECOND]), at most [LONGEST_HOLD_MS] past its
 * last sound, and never into the next cue; one that ran into the next is cut where that starts.
 */
fun linger(cues: List<Cue>): List<Cue> {
    val kept = cues.filter { it.text.isNotBlank() }
    return kept.mapIndexed { i, cue ->
        val chars = cue.text.count { !it.isWhitespace() }
        val toRead = maxOf(SHORTEST_MS, 500L + chars * 1000L / READ_CHARS_PER_SECOND)
        var end = minOf(maxOf(cue.endMs, cue.startMs + toRead), cue.endMs + LONGEST_HOLD_MS)
        kept.getOrNull(i + 1)?.startMs?.takeIf { it > cue.startMs }?.let { end = minOf(end, it) }
        cue.copy(endMs = end)
    }
}

internal fun srtTime(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    val h = clamped / 3_600_000
    val m = clamped / 60_000 % 60
    val s = clamped / 1000 % 60
    return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, clamped % 1000)
}
