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
 * left out of the subtitles.
 */
suspend fun translateLines(
    lines: List<JaLine>,
    translate: suspend (lines: List<String>, before: List<String>) -> List<String>,
    batch: Int = 40,
    context: Int = 5,
    onBatch: (done: Int) -> Unit = {},
): List<Cue> {
    val cues = mutableListOf<Cue>()
    for (from in lines.indices step batch) {
        val part = lines.subList(from, minOf(from + batch, lines.size))
        val before = lines.subList(maxOf(0, from - context), from).map { it.text }
        val answers = translate(part.map { it.text }, before)
        check(answers.size == part.size) { "translation came back with ${answers.size} lines for ${part.size}" }
        part.zip(answers).forEach { (line, ko) -> if (ko.isNotBlank()) cues += Cue(line.startMs, line.endMs, ko.trim()) }
        onBatch(from + part.size)
    }
    return cues
}
