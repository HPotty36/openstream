package dev.openstream.subtitles

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelineTest {
    private val root = Files.createTempDirectory("jobs").toFile()
    private val cache = Files.createTempDirectory("cache").toFile()
    private val store = JobStore(root)
    private val twoSeconds: suspend (String, File, (Float) -> Unit) -> Unit = { _, out, _ -> out.writeBytes(ByteArray(64000)) }
    private val toKorean: suspend (List<String>, List<String>, List<GlossaryEntry>, String) -> List<String> = { lines, _, _, _ -> lines.map { "ko" } }

    private fun job(uri: String) = SubtitleJob(uri, "경기", createdAt = 1)
    private fun pcmOf(uri: String) = File(cache, "${keyOf(uri)}/audio.pcm")

    private fun pipeline(
        extract: suspend (String, File, (Float) -> Unit) -> Unit = twoSeconds,
        engine: () -> SpeechEngine = { FakeEngine() },
        translate: (suspend (List<String>, List<String>, List<GlossaryEntry>, String) -> List<String>)? = toKorean,
        published: MutableList<String> = mutableListOf(),
        frames: ((String) -> Frames?)? = null,
        readPictures: (suspend (List<ByteArray>, List<ScreenLine>, List<GlossaryEntry>, String) -> List<List<ScreenLine>>)? = null,
    ) = SubtitlePipeline(
        store, cache, ModelFiles(File(cache, "models"), emptyList()), extract, { engine() }, { FakeSplitter() },
        { emptyList() }, translate, { _, srt -> published += srt; "content://srt" }, frames, readPictures,
    )

    @Test fun runsAllStages() = runBlocking {
        pipeline().run(job("v"))
        val j = store.get("v")!!
        assertEquals(Stage.DONE, j.stage)
        assertEquals("content://srt", j.srtUri)
        assertNull(j.error)
        assertTrue(File(store.dir("v"), "ko.srt").readText().contains("ko"))
        assertFalse(pcmOf("v").exists())
    }

    // The title says who the video is about, which the translator needs to read misheard names.
    @Test fun theTranslatorIsGivenTheVideosTitle() = runBlocking {
        val titles = mutableListOf<String>()
        pipeline(translate = { lines, _, _, title -> titles += title; lines.map { "ko" } }).run(SubtitleJob("v", "マルティネス好投集", createdAt = 1))
        assertEquals(listOf("マルティネス好投集"), titles)
    }

    @Test fun waitsForKeyAndKeepsTranscript() = runBlocking {
        pipeline(translate = null).run(job("v"))
        assertEquals(Stage.WAITING_FOR_KEY, store.get("v")!!.stage)
        assertTrue(File(store.dir("v"), "transcript.json").exists())
        var extracted = 0
        pipeline(extract = { u, out, p -> extracted++; twoSeconds(u, out, p) }).run(store.get("v")!!.copy(stage = Stage.QUEUED))
        assertEquals(Stage.DONE, store.get("v")!!.stage)
        assertEquals(0, extracted)
    }

    @Test fun noSpeechNeedsNoKey() = runBlocking {
        pipeline(engine = { FakeEngine(emptyList()) }, translate = null).run(job("v"))
        assertEquals(Stage.DONE, store.get("v")!!.stage)
    }

    @Test fun missingKeyAtTranslationWaitsForKey() = runBlocking {
        pipeline(translate = { _, _, _, _ -> throw TranslationException(NO_API_KEY_MESSAGE) }).run(job("v"))
        assertEquals(Stage.WAITING_FOR_KEY, store.get("v")!!.stage)
        assertTrue(File(store.dir("v"), "transcript.json").exists())
    }

    @Test fun wrongKeyWaitsForKey() = runBlocking {
        pipeline(translate = { _, _, _, _ -> throw TranslationException("API 키가 올바르지 않습니다.") }).run(job("v"))
        assertEquals(Stage.WAITING_FOR_KEY, store.get("v")!!.stage)
        assertEquals("API 키가 올바르지 않습니다.", store.get("v")!!.error)
    }

    @Test fun failedTranslationKeepsTranscript() = runBlocking {
        pipeline(translate = { _, _, _, _ -> throw TranslationException("요청 한도를 넘었습니다. 조금 뒤에 다시 시도하세요.") }).run(job("v"))
        assertEquals(Stage.FAILED, store.get("v")!!.stage)
        assertEquals("요청 한도를 넘었습니다. 조금 뒤에 다시 시도하세요.", store.get("v")!!.error)
        assertTrue(File(store.dir("v"), "transcript.json").exists())
    }

    @Test fun retryAfterFailurePublishesOnce() = runBlocking {
        val published = mutableListOf<String>()
        pipeline(translate = { _, _, _, _ -> throw TranslationException("요청 한도를 넘었습니다. 조금 뒤에 다시 시도하세요.") }, published = published).run(job("v"))
        pipeline(published = published).run(store.get("v")!!.copy(stage = Stage.QUEUED))
        assertEquals(Stage.DONE, store.get("v")!!.stage)
        assertNull(store.get("v")!!.error)
        assertEquals(1, published.size)
    }

    @Test fun unreadableVideoFails() = runBlocking {
        pipeline(extract = { _, _, _ -> throw FileNotFoundException() }).run(job("v"))
        assertEquals(Stage.FAILED, store.get("v")!!.stage)
        assertEquals("영상을 열 수 없습니다.", store.get("v")!!.error)
    }

    @Test fun fullDiskFailsCleanly() = runBlocking {
        pipeline(extract = { _, out, _ -> out.writeBytes(ByteArray(10)); throw IOException("write failed: ENOSPC (No space left on device)") }).run(job("v"))
        assertEquals("저장 공간이 부족합니다.", store.get("v")!!.error)
        assertEquals(Stage.FAILED, store.get("v")!!.stage)
        assertFalse(pcmOf("v").exists())
    }

    @Test fun extractsAtOnceWithoutLastingAccess() = runBlocking {
        var opened = 0
        val p = pipeline(extract = { u, out, pr -> opened++; twoSeconds(u, out, pr) })
        p.extractNow(job("v"))
        assertEquals(Stage.QUEUED, store.get("v")!!.stage)
        p.run(store.get("v")!!)
        assertEquals(1, opened)
        assertEquals(Stage.DONE, store.get("v")!!.stage)
    }

    @Test fun removedJobIsNotResurrectedWhenExistingOnlyIsTrue() = runBlocking {
        val j = job("v")
        store.put(j)
        pipeline(extract = { u, out, pr ->
            store.remove(u)
            twoSeconds(u, out, pr)
        }).run(j, existingOnly = true)
        assertNull(store.get("v"))
        assertFalse(store.dir("v").exists())
    }

    @Test fun corruptedTranscriptRecoversByReTranscribing() = runBlocking {
        val j = job("v")
        store.put(j)
        val transcript = File(store.dir("v").apply { mkdirs() }, "transcript.json")
        transcript.writeText("{corrupted")
        pipeline().run(j)
        assertEquals(Stage.DONE, store.get("v")!!.stage)
        assertTrue(File(store.dir("v"), "ko.srt").readText().contains("ko"))
    }

    private class OnePicture : Frames {
        override val durationMs = 3000L
        override fun at(ms: Long) = Picture(byteArrayOf(1), byteArrayOf(1))
        override fun close() {}
    }

    private val caption: suspend (List<ByteArray>, List<ScreenLine>, List<GlossaryEntry>, String) -> List<List<ScreenLine>> =
        { pictures, _, _, _ -> pictures.map { listOf(ScreenLine("速報", "속보")) } }

    @Test fun textOnScreenGoesIntoTheSubtitlesAtTheTop() = runBlocking {
        pipeline(frames = { OnePicture() }, readPictures = caption).run(job("v"))
        assertEquals(Stage.DONE, store.get("v")!!.stage)
        assertTrue(File(store.dir("v"), "ko.srt").readText().contains("{\\an8}속보"))
    }

    // A video shared from another app can be gone by the time its turn comes; its sound was taken out earlier.
    @Test fun aVideoWhosePicturesCannotBeOpenedStillGetsItsSpeech() = runBlocking {
        pipeline(frames = { throw FileNotFoundException() }, readPictures = caption).run(job("v"))
        assertEquals(Stage.DONE, store.get("v")!!.stage)
        assertTrue(File(store.dir("v"), "ko.srt").readText().contains("ko"))
    }

    @Test fun whatWasReadOffTheScreenIsNotPaidForTwice() = runBlocking {
        var read = 0
        val counting: suspend (List<ByteArray>, List<ScreenLine>, List<GlossaryEntry>, String) -> List<List<ScreenLine>> =
            { p, b, g, t -> read++; caption(p, b, g, t) }
        pipeline(translate = { _, _, _, _ -> throw TranslationException("x") }, frames = { OnePicture() }, readPictures = counting).run(job("v"))
        assertEquals(Stage.FAILED, store.get("v")!!.stage)
        pipeline(frames = { OnePicture() }, readPictures = counting).run(store.get("v")!!.copy(stage = Stage.QUEUED))
        assertEquals(Stage.DONE, store.get("v")!!.stage)
        assertEquals(1, read)
    }

    @Test fun withScreenTextSwitchedOffNothingIsRead() = runBlocking {
        var read = 0
        pipeline(frames = { null }, readPictures = { p, b, g, t -> read++; caption(p, b, g, t) }).run(job("v"))
        assertEquals(Stage.DONE, store.get("v")!!.stage)
        assertEquals(0, read)
        assertFalse(File(store.dir("v"), "ko.srt").readText().contains("an8"))
    }

    // Reading the screen is the extra; a request that fails there must not cost the video its subtitles.
    @Test fun whenTheScreenCannotBeReadTheSpeechStillGetsItsSubtitlesAndTheJobSaysSo() = runBlocking {
        pipeline(frames = { OnePicture() }, readPictures = { _, _, _, _ -> throw TranslationException("요청 한도를 넘었습니다.") }).run(job("v"))
        val j = store.get("v")!!
        assertEquals(Stage.DONE, j.stage)
        assertEquals(SCREEN_NOT_READ_MESSAGE, j.error)
        assertTrue(File(store.dir("v"), "ko.srt").readText().contains("ko"))
    }

    @Test fun aMissingKeyWhileReadingTheScreenWaitsForOne() = runBlocking {
        pipeline(frames = { OnePicture() }, readPictures = { _, _, _, _ -> throw TranslationException(NO_API_KEY_MESSAGE) }).run(job("v"))
        assertEquals(Stage.WAITING_FOR_KEY, store.get("v")!!.stage)
    }
}
