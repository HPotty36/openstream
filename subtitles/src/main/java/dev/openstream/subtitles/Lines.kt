package dev.openstream.subtitles

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong

/** One recognised character (or piece) and when it starts, in seconds. */
data class TimedToken(val text: String, val startSec: Double)

/** A Japanese subtitle line, in milliseconds of the whole file. */
data class JaLine(val startMs: Long, val endMs: Long, val text: String)

/**
 * Cuts the tokens of one stretch of speech into lines that can stay on screen. A new line starts after
 * a pause, but never leaves fewer than [minChars] characters on either side: the recogniser times the
 * first and last sounds of a stretch apart from the rest, so a pause there is not one. A line of more
 * than [maxChars] characters, or one that would run past [maxSec], is then cut where a word most likely
 * ends. [endSec] is where the stretch ends.
 */
fun splitLines(
    tokens: List<TimedToken>,
    endSec: Double,
    maxSec: Double = 7.0,
    pauseSec: Double = 0.5,
    maxChars: Int = 24,
    minChars: Int = 3,
): List<JaLine> {
    val kept = settled(withMarks(tokens.filter { it.text.isNotBlank() }), pauseSec, minChars)
    val left = IntArray(kept.size + 1)
    for (i in kept.indices.reversed()) left[i] = left[i + 1] + letters(kept[i].text)
    val pauses = mutableListOf<MutableList<TimedToken>>()
    for ((i, token) in kept.withIndex()) {
        val line = pauses.lastOrNull()
        val pause = if (line == null) 0.0 else token.startSec - line.last().startSec
        // A word shouted long ("ゲーームセット") has a pause inside it; only a long one is taken for a break there.
        val newLine = line == null ||
            chars(line) >= minChars && left[i] >= minChars && pause > if (insideWord(line.last(), token)) 4 * pauseSec else pauseSec
        if (newLine) pauses += mutableListOf(token) else line += token
    }
    val groups = pauses.flatMap { fit(it, maxSec - 0.5, maxChars, minChars) }
    return groups.mapIndexed { i, group ->
        val start = group.first().startSec
        val next = groups.getOrNull(i + 1)?.first()?.startSec
        // The last line ends soon after its last sound, not where the stretch does: the rest may be noise.
        var end = if (next == null) minOf(endSec, group.last().startSec + 0.6, start + maxSec) else minOf(next, group.last().startSec + 0.4, start + maxSec)
        if (end - start < 1.0) end = min(start + 1.0, next ?: Double.MAX_VALUE)
        JaLine(ms(start), ms(end), group.joinToString("") { it.text })
    }
}

private const val SENTENCE_END = "。！？!?"
private const val MARKS = "$SENTENCE_END、，,.…"

/**
 * The recogniser writes 、。！？ as tokens of their own and times them where the stretch ends, not where the word
 * before them does. Each goes onto the token before it, so it takes no time and never starts a line; one with
 * nothing before it goes.
 */
private fun withMarks(tokens: List<TimedToken>): List<TimedToken> {
    val out = mutableListOf<TimedToken>()
    for (token in tokens) {
        if (token.text.all { it in MARKS }) {
            if (out.isNotEmpty()) out[out.lastIndex] = out.last().copy(text = out.last().text + token.text)
        } else out += token
    }
    return out
}

/**
 * The recogniser times the first sounds of a stretch at its very start and the last ones at its very end, apart from
 * the rest. Up to [minChars] characters set off by a pause at either end are moved next to the rest.
 */
private fun settled(tokens: List<TimedToken>, pauseSec: Double, minChars: Int): List<TimedToken> {
    val step = 0.15
    val out = tokens.toMutableList()
    val totalLetters = chars(out)
    var chars = 0
    var head = 0
    for (k in 1 until out.size) {
        chars += letters(out[k - 1].text)
        if (chars > minChars || totalLetters - chars <= minChars) break
        if (out[k].startSec - out[k - 1].startSec > pauseSec) head = k
    }
    for (j in 0 until head) out[j] = out[j].copy(startSec = (out[head].startSec - step * (head - j)).coerceAtLeast(0.0))
    chars = 0
    var tail = out.size
    for (k in out.size - 1 downTo 1) {
        chars += letters(out[k].text)
        if (chars > minChars) break
        if (out[k].startSec - out[k - 1].startSec > pauseSec) tail = k
    }
    for (j in tail until out.size) out[j] = out[j].copy(startSec = out[tail - 1].startSec + step * (j - tail + 1))
    return out
}

/**
 * A line too long to read in one go is cut in two where a word most likely ends, near the middle, and each half
 * again if need be. Neither half has fewer than [minChars] characters.
 */
private fun fit(line: List<TimedToken>, spanSec: Double, maxChars: Int, minChars: Int): List<List<TimedToken>> {
    val total = chars(line)
    if (total <= maxChars && line.last().startSec - line.first().startSec < spanSec) return listOf(line)
    var best = -1
    var bestScore = Double.NEGATIVE_INFINITY
    var before = 0
    for (i in 1 until line.size) {
        before += letters(line[i - 1].text)
        if (before < minChars || total - before < minChars) continue
        val score = wordEnd(line[i - 1], line[i]) - 2.0 * abs(2 * before - total) / total
        if (score > bestScore) {
            bestScore = score
            best = i
        }
    }
    if (best < 0) return listOf(line)
    return fit(line.subList(0, best), spanSec, maxChars, minChars) + fit(line.subList(best, line.size), spanSec, maxChars, minChars)
}

private const val NEVER_FIRST = "ぁぃぅぇぉっゃゅょゎゕゖァィゥェォッャュョヮヵヶーんン"

/** True between two characters that are surely one word: a run of katakana, or a sound that never starts a word. */
private fun insideWord(before: TimedToken, after: TimedToken): Boolean {
    val a = before.text.last()
    val b = after.text.first()
    return b in NEVER_FIRST || a == 'っ' || a == 'ッ' || katakana(a) && katakana(b)
}

/**
 * How likely a word ends between two recognised characters. Japanese has no spaces, so this goes by the kind of
 * character: a run of kanji or of katakana is one word, a small kana or ー or ん never starts one, kana after a
 * particle or a sentence end (た, す, ね) usually does. A short silence between them counts for it too.
 */
private fun wordEnd(before: TimedToken, after: TimedToken): Double {
    val a = before.text.last()
    val b = after.text.first()
    var score = 0.0
    if (b in NEVER_FIRST) score -= 10
    if (kanji(a) && kanji(b) || katakana(a) && katakana(b)) score -= 3
    if (hiragana(a) && (kanji(b) || katakana(b))) score += 2
    if (a in "たすね") score += 1
    if (a in SENTENCE_END) score += 4 else if (a in MARKS) score += 2
    return score + ((after.startSec - before.startSec - 0.15) * 5).coerceIn(0.0, 2.5)
}

private fun hiragana(c: Char) = c in 'ぁ'..'ゟ'

private fun katakana(c: Char) = c in '゠'..'ヿ' || c in 'ｦ'..'ﾟ'

private fun kanji(c: Char) = c in '一'..'鿿' || c in '㐀'..'䶿' || c == '々'

/** What is said in [tokens]: a mark is not a character of a line, or "はい。" would be long enough for one of its own. */
private fun chars(tokens: List<TimedToken>) = tokens.sumOf { letters(it.text) }

/**
 * A line of fewer than [minChars] characters is mostly a scrap of a word: it joins the next line when that
 * starts within [joinGapMs], else the previous one when that ended within [joinGapMs], else it goes. A join that
 * would keep a line on screen longer than [maxMs] is not made.
 */
fun dropFragments(lines: List<JaLine>, minChars: Int = 3, joinGapMs: Long = 1000, maxMs: Long = 7000): List<JaLine> {
    val out = mutableListOf<JaLine>()
    var carried: JaLine? = null
    for ((i, original) in lines.withIndex()) {
        val line = carried?.let { JaLine(it.startMs, original.endMs, it.text + original.text) } ?: original
        val prev = out.lastOrNull()
        // A stretch cut inside a word: the rest of the word is the start of this line.
        if (carried == null && prev != null && (line.text.firstOrNull() ?: ' ') in NEVER_FIRST &&
            line.startMs - prev.endMs <= joinGapMs && line.endMs - prev.startMs <= maxMs
        ) {
            out[out.lastIndex] = JaLine(prev.startMs, line.endMs, prev.text + line.text)
            continue
        }
        carried = null
        val closed = line.text.lastOrNull()?.let { it in SENTENCE_END } == true
        if (letters(line.text) >= minChars || closed && line.text.any { kanji(it) || katakana(it) }) {
            out += line
            continue
        }
        val next = lines.getOrNull(i + 1)
        when {
            next != null && next.startMs - line.endMs <= joinGapMs && next.endMs - line.startMs <= maxMs -> carried = line
            prev != null && line.startMs - prev.endMs <= joinGapMs && line.endMs - prev.startMs <= maxMs ->
                out[out.lastIndex] = JaLine(prev.startMs, line.endMs, prev.text + line.text)
        }
    }
    return out
}

/** A long stretch of speech that came out as almost nothing: what was said there is likely missing. */
fun isMissed(durationSec: Double, text: String): Boolean = durationSec > 5.0 && letters(text) <= 3

/** The characters of [text] that are said: not spaces, not marks. */
internal fun letters(text: String) = text.count { !it.isWhitespace() && it !in MARKS }

/** [text] without the marks it ends with. */
internal fun withoutEndMarks(text: String) = text.trimEnd { it in MARKS || it.isWhitespace() }

private fun ms(sec: Double): Long = (sec * 1000).roundToLong()
