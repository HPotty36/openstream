package dev.openstream.subtitles

import kotlin.math.abs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** How far apart the pictures read for on-screen text are. A caption is up for about this long at least. */
const val SCREEN_STEP_MS = 3000L
private const val SCREEN_LONGEST_MS = 7000L
private const val SCREEN_AGAIN_MS = 60_000L
private const val SCREEN_LINES = 3
private const val SAME_CELL = 6

/** A piece of text shown in the picture, and what it says in Korean. */
data class ScreenLine(val ja: String, val ko: String)

/** The text in the picture at [atMs]. */
data class ScreenFrame(val atMs: Long, val lines: List<ScreenLine>)

/** What has been read off the picture so far; [doneMs] is where to go on from. */
data class ScreenText(val doneMs: Long = 0, val complete: Boolean = false, val frames: List<ScreenFrame> = emptyList())

fun ScreenText.toJson(): String = buildJsonObject {
    put("version", 1)
    put("doneMs", doneMs)
    put("complete", complete)
    putJsonArray("frames") {
        frames.forEach { frame ->
            addJsonObject {
                put("t", frame.atMs)
                putJsonArray("l") { frame.lines.forEach { addJsonObject { put("j", it.ja); put("k", it.ko) } } }
            }
        }
    }
}.toString()

fun screenTextOf(json: String): ScreenText {
    val root = Json.parseToJsonElement(json).jsonObject
    return ScreenText(
        doneMs = root.getValue("doneMs").jsonPrimitive.long,
        complete = root.getValue("complete").jsonPrimitive.boolean,
        frames = root.getValue("frames").jsonArray.map { it.jsonObject }.map { frame ->
            ScreenFrame(
                frame.getValue("t").jsonPrimitive.long,
                frame.getValue("l").jsonArray.map { it.jsonObject }.map { ScreenLine(it.getValue("j").jsonPrimitive.content, it.getValue("k").jsonPrimitive.content) },
            )
        },
    )
}

/** One picture of a video: [jpeg] to be read, and [thumb], a few grey cells that tell whether it changed. */
class Picture(val jpeg: ByteArray, val thumb: ByteArray)

/** A video's pictures; null where none can be taken. */
interface Frames : AutoCloseable {
    val durationMs: Long
    fun at(ms: Long): Picture?
}

/**
 * A picture's thumb: its ARGB [pixels] cut into [cols] x [rows] cells, each cell's average brightness as a byte.
 * Averaging a whole cell smooths out encoding noise, so two thumbs differ only where the picture did.
 */
fun greyCells(pixels: IntArray, width: Int, height: Int, cols: Int = 32, rows: Int = 18): ByteArray {
    val sums = LongArray(cols * rows)
    val counts = IntArray(cols * rows)
    for (y in 0 until height) {
        val row = (y * rows / height) * cols
        for (x in 0 until width) {
            val p = pixels[y * width + x]
            val cell = row + x * cols / width
            sums[cell] += (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
            counts[cell]++
        }
    }
    return ByteArray(cols * rows) { if (counts[it] == 0) 0 else (sums[it] / counts[it]).toByte() }
}

/** True when no cell of the two thumbs differs by more than encoding noise. */
fun samePicture(a: ByteArray, b: ByteArray): Boolean =
    a.size == b.size && a.indices.all { abs((a[it].toInt() and 0xFF) - (b[it].toInt() and 0xFF)) <= SAME_CELL }

private const val NONE = -1
private const val SAME = -2

/**
 * Reads the text off a picture every [stepMs], [batch] pictures to a request, going on from [from] and handing
 * [save] what there is after every request. A picture that did not change since the one before is not sent; it
 * says what that one said. [read] is told what was on screen just before, so the same caption comes back spelled
 * the same. An answer for the wrong number of pictures is asked again in halves.
 */
suspend fun readScreen(
    frames: Frames,
    from: ScreenText,
    read: suspend (pictures: List<ByteArray>, before: List<ScreenLine>) -> List<List<ScreenLine>>,
    save: (ScreenText) -> Unit,
    batch: Int = 8,
    stepMs: Long = SCREEN_STEP_MS,
    onProgress: (Float) -> Unit = {},
): ScreenText = frames.use { video ->
    suspend fun ask(pictures: List<ByteArray>, before: List<ScreenLine>): List<List<ScreenLine>> {
        val answers = read(pictures, before)
        if (answers.size == pictures.size) return answers
        if (pictures.size == 1) return listOf(answers.flatten())
        val middle = pictures.size / 2
        val first = ask(pictures.subList(0, middle), before)
        return first + ask(pictures.subList(middle, pictures.size), first.last())
    }

    val length = video.durationMs
    var done = from
    var at = from.doneMs
    var lastThumb: ByteArray? = null
    while (at < length) {
        val times = mutableListOf<Long>()
        val slots = mutableListOf<Int>()
        val pictures = mutableListOf<ByteArray>()
        while (at < length && pictures.size < batch) {
            currentCoroutineContext().ensureActive()
            val picture = video.at(at)
            val known = lastThumb
            times += at
            when {
                picture == null -> {
                    slots += NONE
                    lastThumb = null
                }
                known != null && samePicture(known, picture.thumb) -> slots += SAME
                else -> {
                    slots += pictures.size
                    pictures += picture.jpeg
                    lastThumb = picture.thumb
                }
            }
            at += stepMs
        }
        var previous = done.frames.lastOrNull()?.lines.orEmpty()
        val answers = if (pictures.isEmpty()) emptyList() else ask(pictures, previous)
        val added = times.zip(slots).map { (time, slot) ->
            previous = when (slot) {
                NONE -> emptyList()
                SAME -> previous
                else -> answers[slot]
            }
            ScreenFrame(time, previous)
        }
        done = ScreenText(at, at >= length, done.frames + added)
        save(done)
        onProgress((at.toFloat() / length).coerceAtMost(1f))
    }
    if (!done.complete) done = done.copy(complete = true).also(save)
    done
}

private const val SPOKEN_AROUND_MS = 6000L
private const val SPOKEN_SHARE = 0.5

private fun pairs(text: String): List<String> = text.filter(Char::isLetterOrDigit).windowed(2)

/**
 * The frames without the captions that only write out what is being said: the speech has its own subtitle, and
 * the same sentence twice on screen is one too many. A caption counts as spoken when at least half of its pairs of
 * characters are in what was heard within a few seconds of it; the recogniser gets some characters wrong.
 */
fun withoutSpoken(frames: List<ScreenFrame>, said: List<JaLine>, stepMs: Long = SCREEN_STEP_MS): List<ScreenFrame> {
    if (said.isEmpty()) return frames
    return frames.map { frame ->
        val heard = said.filter { it.endMs >= frame.atMs - SPOKEN_AROUND_MS && it.startMs <= frame.atMs + stepMs + SPOKEN_AROUND_MS }
            .flatMapTo(HashSet()) { pairs(it.text) }
        if (heard.isEmpty()) return@map frame
        frame.copy(
            lines = frame.lines.filterNot { line ->
                val written = pairs(line.ja)
                written.size >= 3 && written.count { it in heard } >= written.size * SPOKEN_SHARE
            },
        )
    }
}

private class Run(val startMs: Long, var lastMs: Long, val ko: String)

/**
 * Subtitles for the text that was on screen. A caption seen in pictures one after the other is one cue, even when
 * one picture in between was read without it. It comes down after [longestMs], by when it has been read, and one
 * that is back within a minute (a name plate, a score line) is not put up again. Captions up at the same time share
 * a cue, a line each, so no two cues overlap.
 */
fun screenCues(frames: List<ScreenFrame>, stepMs: Long = SCREEN_STEP_MS, longestMs: Long = SCREEN_LONGEST_MS): List<Cue> {
    val open = LinkedHashMap<String, Run>()
    val lastEnd = HashMap<String, Long>()
    val shown = mutableListOf<Cue>()
    fun close(key: String, run: Run) {
        val end = run.lastMs + stepMs
        val again = lastEnd[key]?.let { run.startMs - it < SCREEN_AGAIN_MS } ?: false
        lastEnd[key] = end
        if (!again) shown += Cue(run.startMs, minOf(end, run.startMs + longestMs), run.ko)
    }
    for (frame in frames.sortedBy { it.atMs }) {
        val gone = open.filterValues { frame.atMs - it.lastMs > 2 * stepMs }
        gone.forEach { (key, run) ->
            open.remove(key)
            close(key, run)
        }
        for (line in frame.lines) {
            val key = line.ja.filterNot(Char::isWhitespace)
            val ko = line.ko.trim()
            if (key.isEmpty() || ko.isEmpty()) continue
            val run = open[key]
            if (run != null) run.lastMs = frame.atMs else open[key] = Run(frame.atMs, frame.atMs, ko)
        }
    }
    open.forEach { (key, run) -> close(key, run) }
    return together(shown)
}

private fun together(cues: List<Cue>): List<Cue> {
    val edges = cues.flatMap { listOf(it.startMs, it.endMs) }.distinct().sorted()
    val out = mutableListOf<Cue>()
    for ((from, to) in edges.zipWithNext()) {
        val text = cues.filter { it.startMs <= from && it.endMs >= to }.sortedBy { it.startMs }.takeLast(SCREEN_LINES).joinToString("\n") { it.text }
        if (text.isEmpty()) continue
        val last = out.lastOrNull()
        if (last != null && last.endMs == from && last.text == text) out[out.lastIndex] = last.copy(endMs = to) else out += Cue(from, to, text)
    }
    return out
}
