package dev.openstream.subtitles

import java.io.IOException

const val NO_API_KEY_MESSAGE = "설정에서 Anthropic API 키를 먼저 저장하세요."
const val WRONG_API_KEY_MESSAGE = "API 키가 올바르지 않습니다."

/** A translation that did not come back; the message is for the user. */
class TranslationException(message: String) : IOException(message) {
    /** True when only saving a (different) API key can make it work. */
    val needsKey: Boolean get() = message == NO_API_KEY_MESSAGE || message == WRONG_API_KEY_MESSAGE
}

/**
 * Translates the lines in batches of [batch], each sent with the [context] Japanese lines just before it so a
 * sentence cut between batches still reads right. A blank answer means the line could not be understood; it is
 * left out of the subtitles. Broken-up speech sometimes comes back with two lines merged, or not translated at
 * all: a batch whose answer has the wrong number of lines or any Japanese in it is asked again in halves. A single
 * line answered in pieces is joined; one still answered in Japanese is left out.
 */
suspend fun translateLines(
    lines: List<JaLine>,
    translate: suspend (lines: List<String>, before: List<String>) -> List<String>,
    batch: Int = 40,
    context: Int = 5,
    onBatch: (done: Int) -> Unit = {},
): List<Cue> {
    val cues = mutableListOf<Cue>()
    var done = 0
    suspend fun ask(from: Int, to: Int) {
        val part = lines.subList(from, to)
        val before = lines.subList(maxOf(0, from - context), from).map { it.text }
        val answers = translate(part.map { it.text }, before)
        if (answers.size != part.size && part.size > 1) {
            val middle = (from + to) / 2
            ask(from, middle)
            ask(middle, to)
            return
        }
        if (answers.size == part.size && answers.any(::untranslated) && part.size > 1) {
            if (answers.all(::untranslated)) {
                val middle = (from + to) / 2
                ask(from, middle)
                ask(middle, to)
                return
            }
            val fixed = answers.toMutableList()
            for (i in part.indices) {
                if (!untranslated(fixed[i])) continue
                val lineIndex = from + i
                val singleBefore = lines.subList(maxOf(0, lineIndex - context), lineIndex).map { it.text }
                val retried = translate(listOf(part[i].text), singleBefore)
                fixed[i] = if (retried.size == 1) retried[0] else retried.joinToString(" ")
            }
            part.zip(fixed).forEach { (line, ko) -> if (ko.isNotBlank() && !untranslated(ko)) cues += Cue(line.startMs, line.endMs, ko.trim()) }
            done += part.size
            onBatch(done)
            return
        }
        val fitted = if (answers.size == part.size) answers else listOf(answers.joinToString(" "))
        part.zip(fitted).forEach { (line, ko) -> if (ko.isNotBlank() && !untranslated(ko)) cues += Cue(line.startMs, line.endMs, ko.trim()) }
        done += part.size
        onBatch(done)
    }
    for (from in lines.indices step batch) ask(from, minOf(from + batch, lines.size))
    return cues
}

/** Kana or CJK ideographs in an answer: it is still Japanese/Chinese. The middle dot ・ is left alone. */
private fun untranslated(text: String) = text.any {
    it in 'ぁ'..'ゟ' ||
        it in '゠'..'ヺ' ||
        it in 'ー'..'ヿ' ||
        it in 'ｦ'..'ﾟ' ||
        it in '\u4E00'..'\u9FFF' ||
        it in '\u3400'..'\u4DBF' ||
        it in '\uF900'..'\uFAFF'
}
