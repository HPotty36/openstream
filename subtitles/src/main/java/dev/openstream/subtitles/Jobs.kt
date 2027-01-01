package dev.openstream.subtitles

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

enum class Stage { QUEUED, PREPARING, EXTRACTING, TRANSCRIBING, READING_SCREEN, TRANSLATING, WAITING_FOR_KEY, DONE, FAILED }

/** Subtitles for one video, from the queue to the finished SRT. [progress] is 0–1 within the current stage. */
data class SubtitleJob(
    val uri: String,
    val title: String,
    val stage: Stage = Stage.QUEUED,
    val progress: Float = 0f,
    val missed: Int = 0,
    val error: String? = null,
    val srtUri: String? = null,
    val createdAt: Long,
)

/** A short name for a video's folders: the first 16 hex characters of the SHA-1 of its URI. */
fun keyOf(uri: String): String =
    MessageDigest.getInstance("SHA-1").digest(uri.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

/** Writes the whole of [text] or nothing: a crash halfway leaves the earlier file as it was. */
internal fun File.writeAtomically(text: String) {
    parentFile?.mkdirs()
    val part = File(parentFile, "$name.part")
    try {
        part.writeText(text)
        try {
            Files.move(part.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(part.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } catch (e: Throwable) {
        part.delete()
        throw e
    }
}

private val RUNNING = setOf(Stage.QUEUED, Stage.PREPARING, Stage.EXTRACTING, Stage.TRANSCRIBING, Stage.READING_SCREEN, Stage.TRANSLATING)

/** The jobs, one folder each under [root] (`job.json`, `transcript.json`, `ko.srt`), kept across restarts. */
class JobStore(private val root: File) {
    private val _jobs = MutableStateFlow(load())
    /** By video URI. */
    val jobs: StateFlow<Map<String, SubtitleJob>> = _jobs
    // Jobs something in this process is working on right now, so the queue does not pick them up a second time.
    private val held = mutableSetOf<String>()

    private fun load(): Map<String, SubtitleJob> = root.listFiles().orEmpty()
        .mapNotNull { dir -> File(dir, "job.json").takeIf { it.isFile }?.let { runCatching { jobOf(it.readText()) }.getOrNull() } }
        .associateBy { it.uri }

    fun get(uri: String): SubtitleJob? = _jobs.value[uri]

    fun dir(uri: String) = File(root, keyOf(uri))

    @Synchronized fun put(job: SubtitleJob) {
        File(dir(job.uri), "job.json").writeAtomically(job.toJson())
        _jobs.value = _jobs.value + (job.uri to job)
    }

    /** Changes a job that is still there; null when it was removed. */
    @Synchronized fun update(uri: String, change: (SubtitleJob) -> SubtitleJob): SubtitleJob? {
        val job = _jobs.value[uri] ?: return null
        return change(job).also(::put)
    }

    /** Updates in memory even if persisting to disk fails (e.g. ENOSPC), so failure state is never lost. */
    @Synchronized fun updateBestEffort(uri: String, change: (SubtitleJob) -> SubtitleJob): SubtitleJob? {
        val job = _jobs.value[uri] ?: return null
        val updated = change(job)
        runCatching { File(dir(updated.uri), "job.json").writeAtomically(updated.toJson()) }
        _jobs.value = _jobs.value + (updated.uri to updated)
        return updated
    }

    /** Atomically writes an artifact inside the job folder only while the job still exists in the store. */
    @Synchronized fun writeFile(uri: String, name: String, text: String): Boolean {
        if (uri !in _jobs.value) return false
        File(dir(uri), name).writeAtomically(text)
        return true
    }

    /**
     * Puts every job at [stage] back in the queue, with [before] run on each first; how many there were.
     * For jobs that waited for a key once one is saved, and finished ones to be translated again.
     */
    @Synchronized fun requeue(stage: Stage, before: (SubtitleJob) -> Unit = {}): Int {
        val found = _jobs.value.values.filter { it.stage == stage }
        found.forEach {
            before(it)
            put(it.copy(stage = Stage.QUEUED, progress = 0f, error = null))
        }
        return found.size
    }

    @Synchronized fun remove(uri: String) {
        _jobs.value = _jobs.value - uri
        dir(uri).deleteRecursively()
    }

    /** The oldest job that is not finished, failed or waiting for a key, leaving out held ones. */
    @Synchronized fun next(): SubtitleJob? =
        _jobs.value.values.filter { it.stage in RUNNING && it.uri !in held }.minByOrNull { it.createdAt }

    /** False when the job is held already. */
    @Synchronized fun hold(uri: String): Boolean = held.add(uri)

    @Synchronized fun release(uri: String) {
        held.remove(uri)
    }

    /** True while something in this process is working on a job. */
    @Synchronized fun busy(): Boolean = held.isNotEmpty()
}

private fun SubtitleJob.toJson(): String = buildJsonObject {
    put("version", 1)
    put("uri", uri)
    put("title", title)
    put("stage", stage.name)
    put("progress", progress)
    put("missed", missed)
    put("error", error)
    put("srtUri", srtUri)
    put("createdAt", createdAt)
}.toString()

private fun jobOf(json: String): SubtitleJob {
    val o = Json.parseToJsonElement(json).jsonObject
    fun text(key: String) = o[key]?.jsonPrimitive?.takeIf { it.isString }?.content
    return SubtitleJob(
        uri = text("uri")!!,
        title = text("title").orEmpty(),
        stage = Stage.valueOf(text("stage")!!),
        progress = o.getValue("progress").jsonPrimitive.float,
        missed = o.getValue("missed").jsonPrimitive.int,
        error = text("error"),
        srtUri = text("srtUri"),
        createdAt = o.getValue("createdAt").jsonPrimitive.long,
    )
}
