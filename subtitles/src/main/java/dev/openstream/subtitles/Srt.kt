package dev.openstream.subtitles

/** One subtitle on screen from [startMs] to [endMs]. */
data class Cue(val startMs: Long, val endMs: Long, val text: String)

/** The cues as a SubRip file; blank ones are left out and the rest numbered from 1. */
fun writeSrt(cues: List<Cue>): String = cues.filter { it.text.isNotBlank() }
    .mapIndexed { i, cue -> "${i + 1}\n${srtTime(cue.startMs)} --> ${srtTime(cue.endMs)}\n${cue.text.trim()}\n" }
    .joinToString("\n")

internal fun srtTime(ms: Long): String {
    val h = ms / 3_600_000
    val m = ms / 60_000 % 60
    val s = ms / 1000 % 60
    return "%02d:%02d:%02d,%03d".format(h, m, s, ms % 1000)
}
