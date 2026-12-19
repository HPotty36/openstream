package dev.openstream.subtitles

/** One subtitle on screen from [startMs] to [endMs]. */
data class Cue(val startMs: Long, val endMs: Long, val text: String)

/** The cues as a SubRip file; blank ones are left out and the rest numbered from 1. */
fun writeSrt(cues: List<Cue>): String = cues.filter { it.text.isNotBlank() }
    .mapIndexed { i, cue -> "${i + 1}\n${srtTime(cue.startMs)} --> ${srtTime(cue.endMs)}\n${cue.text.trim()}\n" }
    .joinToString("\n")

private const val READ_CHARS_PER_SECOND = 12
private const val SHORTEST_MS = 1200L
private const val LONGEST_HOLD_MS = 2000L

/**
 * A cue's times are when its line is said, and a short line said fast is gone before it is read. Each cue stays up
 * long enough to read (half a second to find it, then [READ_CHARS_PER_SECOND]), at most [LONGEST_HOLD_MS] past its
 * last sound, and never into the next cue; one that ran into the next is cut where that starts.
 */
fun linger(cues: List<Cue>): List<Cue> = cues.mapIndexed { i, cue ->
    val chars = cue.text.count { !it.isWhitespace() }
    val toRead = maxOf(SHORTEST_MS, 500L + chars * 1000L / READ_CHARS_PER_SECOND)
    var end = minOf(maxOf(cue.endMs, cue.startMs + toRead), cue.endMs + LONGEST_HOLD_MS)
    cues.getOrNull(i + 1)?.startMs?.takeIf { it > cue.startMs }?.let { end = minOf(end, it) }
    cue.copy(endMs = end)
}

internal fun srtTime(ms: Long): String {
    val h = ms / 3_600_000
    val m = ms / 60_000 % 60
    val s = ms / 1000 % 60
    return "%02d:%02d:%02d,%03d".format(h, m, s, ms % 1000)
}
