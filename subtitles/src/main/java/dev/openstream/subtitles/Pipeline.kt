package dev.openstream.subtitles

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException

/** On a finished job whose speech got subtitles but whose screen text could not be read. */
const val SCREEN_NOT_READ_MESSAGE = "화면 글자는 읽지 못했습니다."

private class JobRemoved : Exception()
private class ModelDownloadFailed(cause: Exception) : Exception(cause)

/**
 * Takes one job through its stages: models, audio, transcript, translation, publishing. A stage whose result is
 * already on disk is skipped, so a job that stopped for any reason goes on from where it was when run again.
 * [translate] is null while no API key is saved.
 */
class SubtitlePipeline(
    private val store: JobStore,
    private val cacheRoot: File,
    private val models: ModelFiles,
    private val extract: suspend (uri: String, out: File, progress: (Float) -> Unit) -> Unit,
    private val engine: (hotwords: List<String>) -> SpeechEngine,
    private val splitter: () -> SpeechSplitter,
    private val glossary: suspend () -> List<GlossaryEntry>,
    private val translate: (suspend (lines: List<String>, before: List<String>, glossary: List<GlossaryEntry>, title: String) -> List<String>)?,
    private val publish: suspend (SubtitleJob, String) -> String?,
    /** The video's pictures, for the text shown in them; null from it while that is switched off. */
    private val frames: ((uri: String) -> Frames?)? = null,
    private val readPictures: (suspend (pictures: List<ByteArray>, before: List<ScreenLine>, glossary: List<GlossaryEntry>, title: String) -> List<List<ScreenLine>>)? = null,
) {
    private fun work(uri: String) = File(cacheRoot, keyOf(uri))
    private fun pcm(uri: String) = File(work(uri), "audio.pcm")
    private fun transcriptFile(uri: String) = File(store.dir(uri), "transcript.json")
    private fun srtFile(uri: String) = File(store.dir(uri), "ko.srt")

    private fun savedTranscript(uri: String): Transcript {
        val file = transcriptFile(uri)
        if (!file.exists()) return Transcript()
        return runCatching { transcriptOf(file.readText()) }.getOrElse {
            file.delete()
            Transcript()
        }
    }

    suspend fun run(job: SubtitleJob, existingOnly: Boolean = false) = guarded(job, existingOnly) {
        var screenFailed = false
        prepare(job.uri)
        var transcript = savedTranscript(job.uri)
        if (!transcript.complete) {
            if (!pcm(job.uri).exists()) extractAudio(job.uri)
            val hotwords = glossary().map { it.ja }
            report(job.uri, Stage.TRANSCRIBING)
            transcript = engine(hotwords).use { e ->
                splitter().use { s ->
                    transcribe(
                        pcm(job.uri),
                        transcript,
                        e,
                        s,
                        { if (!store.writeFile(job.uri, "transcript.json", it.toJson())) throw JobRemoved() },
                    ) {
                        report(job.uri, Stage.TRANSCRIBING, it)
                    }
                }
            }
        }
        work(job.uri).deleteRecursively()
        val srt = srtFile(job.uri)
        if (!srt.exists()) {
            // Before the speech is translated: what is read is saved as it comes, so a run that stops later keeps it.
            val onScreen = screenCues(withoutSpoken(screenText(job) { screenFailed = true }.frames, transcript.lines))
            val cues = if (transcript.lines.isEmpty()) emptyList() else {
                val ask = translate ?: run {
                    store.update(job.uri) { it.copy(stage = Stage.WAITING_FOR_KEY, progress = 0f, error = null) } ?: throw JobRemoved()
                    return@guarded
                }
                report(job.uri, Stage.TRANSLATING)
                val terms = glossary()
                translateLines(transcript.lines, { lines, before -> ask(lines, before, terms, job.title) }) {
                    report(job.uri, Stage.TRANSLATING, it.toFloat() / transcript.lines.size)
                }
            }
            if (!store.writeFile(job.uri, "ko.srt", writeSrt(linger(cues), onScreen))) throw JobRemoved()
        }
        val published = publish(store.get(job.uri) ?: throw JobRemoved(), srt.readText())
        store.update(job.uri) {
            it.copy(stage = Stage.DONE, progress = 1f, missed = transcript.missed.size, error = if (screenFailed) SCREEN_NOT_READ_MESSAGE else null, srtUri = published ?: it.srtUri)
        } ?: throw JobRemoved()
    }

    /**
     * The text shown in the video's pictures, read now or taken from what an earlier run saved. A video that cannot
     * be opened any more (one shared from another app) has none; its speech still gets subtitles.
     */
    private suspend fun screenText(job: SubtitleJob, onFailed: () -> Unit): ScreenText = try {
        readScreenText(job)
    } catch (e: CancellationException) {
        throw e
    } catch (e: JobRemoved) {
        throw e
    } catch (e: Exception) {
        // A key that is missing or wrong stops the speech as well; anything else costs only the screen text.
        if (e is TranslationException && e.needsKey) throw e
        onFailed()
        val file = File(store.dir(job.uri), "screen.json")
        if (file.exists()) runCatching { screenTextOf(file.readText()) }.getOrElse { ScreenText() } else ScreenText()
    }

    private suspend fun readScreenText(job: SubtitleJob): ScreenText {
        val open = frames ?: return ScreenText()
        val ask = readPictures ?: return ScreenText()
        val video = try {
            open(job.uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return ScreenText()
        val file = File(store.dir(job.uri), "screen.json")
        val saved = if (file.exists()) runCatching { screenTextOf(file.readText()) }.getOrElse { ScreenText() } else ScreenText()
        if (saved.complete) {
            video.close()
            return saved
        }
        try {
            report(job.uri, Stage.READING_SCREEN)
        } catch (e: Throwable) {
            video.close()
            throw e
        }
        val terms = glossary()
        return readScreen(
            video,
            saved,
            { pictures, before -> ask(pictures, before, terms, job.title) },
            { if (!store.writeFile(job.uri, "screen.json", it.toJson())) throw JobRemoved() },
        ) { report(job.uri, Stage.READING_SCREEN, it) }
    }

    /** Takes the audio out now, for a video the app may not be allowed to open later; the job stays queued. */
    suspend fun extractNow(job: SubtitleJob) = guarded(job.copy(stage = Stage.QUEUED, progress = 0f), existingOnly = false) {
        if (!savedTranscript(job.uri).complete && !pcm(job.uri).exists()) extractAudio(job.uri)
        store.update(job.uri) { it.copy(stage = Stage.QUEUED, progress = 0f) } ?: throw JobRemoved()
    }

    private suspend fun guarded(job: SubtitleJob, existingOnly: Boolean, block: suspend () -> Unit) {
        if (!store.hold(job.uri)) return
        try {
            if (existingOnly) {
                store.update(job.uri) { it.copy(error = null) } ?: return
            } else {
                store.put(job.copy(error = null))
            }
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: JobRemoved) {
            work(job.uri).deleteRecursively()
            if (store.get(job.uri) == null) store.dir(job.uri).deleteRecursively()
        } catch (e: Exception) {
            val waits = e is TranslationException && e.needsKey
            store.updateBestEffort(job.uri) {
                it.copy(stage = if (waits) Stage.WAITING_FOR_KEY else Stage.FAILED, progress = 0f, error = if (waits) e.message else failureMessage(e))
            }
        } finally {
            store.release(job.uri)
        }
    }

    private suspend fun prepare(uri: String) {
        if (models.missing().isEmpty()) return
        report(uri, Stage.PREPARING)
        try {
            models.download { report(uri, Stage.PREPARING, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: JobRemoved) {
            throw e
        } catch (e: Exception) {
            throw ModelDownloadFailed(e)
        }
    }

    // pcm existing means the audio is complete, so anything cut off on the way is removed.
    private suspend fun extractAudio(uri: String) {
        val pcm = pcm(uri)
        pcm.parentFile?.mkdirs()
        report(uri, Stage.EXTRACTING)
        try {
            extract(uri, pcm) { report(uri, Stage.EXTRACTING, it) }
        } catch (e: Throwable) {
            pcm.delete()
            throw e
        }
    }

    /** Saves the stage, and the progress whenever it moves by a whole percent. */
    private fun report(uri: String, stage: Stage, progress: Float = 0f) {
        val now = store.get(uri) ?: throw JobRemoved()
        if (now.stage == stage && (now.progress * 100).toInt() == (progress * 100).toInt()) return
        store.update(uri) { it.copy(stage = stage, progress = progress) } ?: throw JobRemoved()
    }
}

private fun Throwable.noSpace(): Boolean =
    generateSequence(this) { it.cause }.any { it is IOException && it.message.orEmpty().let { m -> "ENOSPC" in m || "No space" in m } }

/** What the user is told about a job that failed. */
internal fun failureMessage(e: Exception): String = when {
    e.noSpace() -> "저장 공간이 부족합니다."
    e is ModelDownloadFailed -> "모델을 받지 못했습니다. 네트워크를 확인하세요."
    e is FileNotFoundException || e is SecurityException -> "영상을 열 수 없습니다."
    else -> e.message ?: "자막을 만들지 못했습니다."
}
