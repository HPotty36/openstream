package dev.openstream.subtitles

import kotlin.math.min
import kotlin.math.roundToLong

/** One recognised character (or piece) and when it starts, in seconds. */
data class TimedToken(val text: String, val startSec: Double)

/** A Japanese subtitle line, in milliseconds of the whole file. */
data class JaLine(val startMs: Long, val endMs: Long, val text: String)

/**
 * Cuts the tokens of one stretch of speech into lines that can stay on screen: a new line starts
 * after a pause, at [maxChars] characters, or before a line would run past [maxSec], but never leaves
 * fewer than [minChars] characters on either side. The recogniser times the first and last sounds of
 * a stretch apart from the rest, so a pause there is not one. [endSec] is where the stretch ends.
 */
fun splitLines(
    tokens: List<TimedToken>,
    endSec: Double,
    maxSec: Double = 7.0,
    pauseSec: Double = 0.5,
    maxChars: Int = 24,
    minChars: Int = 3,
): List<JaLine> {
    val kept = tokens.filter { it.text.isNotBlank() }
    val left = IntArray(kept.size + 1)
    for (i in kept.indices.reversed()) left[i] = left[i + 1] + kept[i].text.length
    val groups = mutableListOf<MutableList<TimedToken>>()
    for ((i, token) in kept.withIndex()) {
        val line = groups.lastOrNull()
        val chars = line?.sumOf { it.text.length } ?: 0
        val newLine = line == null || chars >= minChars && left[i] >= minChars && (
            token.startSec - line.last().startSec > pauseSec ||
                chars >= maxChars ||
                token.startSec - line.first().startSec >= maxSec - 0.5
            )
        if (newLine) groups += mutableListOf(token) else line += token
    }
    return groups.mapIndexed { i, group ->
        val start = group.first().startSec
        val next = groups.getOrNull(i + 1)?.first()?.startSec
        var end = if (next == null) min(endSec, start + maxSec) else minOf(next, group.last().startSec + 0.4, start + maxSec)
        if (end - start < 1.0) end = min(start + 1.0, next ?: Double.MAX_VALUE)
        JaLine(ms(start), ms(end), group.joinToString("") { it.text })
    }
}

/**
 * A line of fewer than [minChars] characters is mostly a scrap of a word: it joins the next line when that
 * starts within [joinGapMs], else the previous one when that ended within [joinGapMs], else it goes. A join that
 * would keep a line on screen longer than [maxMs] is not made.
 */
fun dropFragments(lines: List<JaLine>, minChars: Int = 3, joinGapMs: Long = 500, maxMs: Long = 7000): List<JaLine> {
    val out = mutableListOf<JaLine>()
    var carried: JaLine? = null
    for ((i, original) in lines.withIndex()) {
        val line = carried?.let { JaLine(it.startMs, original.endMs, it.text + original.text) } ?: original
        carried = null
        if (chars(line.text) >= minChars) {
            out += line
            continue
        }
        val next = lines.getOrNull(i + 1)
        val prev = out.lastOrNull()
        when {
            next != null && next.startMs - line.endMs <= joinGapMs && next.endMs - line.startMs <= maxMs -> carried = line
            prev != null && line.startMs - prev.endMs <= joinGapMs && line.endMs - prev.startMs <= maxMs ->
                out[out.lastIndex] = JaLine(prev.startMs, line.endMs, prev.text + line.text)
        }
    }
    return out
}

/** A long stretch of speech that came out as almost nothing: what was said there is likely missing. */
fun isMissed(durationSec: Double, text: String): Boolean = durationSec > 5.0 && chars(text) <= 3

private fun chars(text: String) = text.count { !it.isWhitespace() }

private fun ms(sec: Double): Long = (sec * 1000).roundToLong()
