package dev.openstream.subtitles

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class JobStoreTest {
    private fun tmp(): File = Files.createTempDirectory("jobs").toFile()
    private fun job(uri: String, stage: Stage, createdAt: Long = 0) = SubtitleJob(uri, "경기 $uri", stage, createdAt = createdAt)

    @Test fun keepsJobsAcrossRestarts() {
        val root = tmp()
        JobStore(root).put(job("a", Stage.TRANSCRIBING).copy(progress = 0.5f, missed = 2, error = "오류", srtUri = "content://srt"))
        assertEquals(job("a", Stage.TRANSCRIBING).copy(progress = 0.5f, missed = 2, error = "오류", srtUri = "content://srt"), JobStore(root).get("a"))
    }

    @Test fun nextIsOldestUnfinished() {
        val store = JobStore(tmp())
        store.put(job("a", Stage.DONE, 1))
        store.put(job("b", Stage.QUEUED, 3))
        store.put(job("c", Stage.TRANSLATING, 2))
        store.put(job("d", Stage.WAITING_FOR_KEY, 0))
        assertEquals("c", store.next()?.uri)
    }

    @Test fun nextSkipsHeldJobs() {
        val store = JobStore(tmp())
        store.put(job("b", Stage.QUEUED, 3))
        store.put(job("c", Stage.EXTRACTING, 2))
        assertFalse(store.busy())
        assertEquals(true, store.hold("c"))
        assertEquals(false, store.hold("c"))
        assertEquals(true, store.busy())
        assertEquals("b", store.next()?.uri)
        store.release("c")
        assertFalse(store.busy())
        assertEquals("c", store.next()?.uri)
    }

    @Test fun requeuePutsJobsOfOneStageBack() {
        val store = JobStore(tmp())
        store.put(job("a", Stage.WAITING_FOR_KEY, 1))
        store.put(job("b", Stage.DONE, 2))
        store.put(job("c", Stage.WAITING_FOR_KEY, 3).copy(error = "API 키가 올바르지 않습니다."))
        val seen = mutableListOf<String>()
        assertEquals(2, store.requeue(Stage.WAITING_FOR_KEY) { seen += it.uri })
        assertEquals(listOf(Stage.QUEUED, Stage.DONE, Stage.QUEUED), listOf("a", "b", "c").map { store.get(it)!!.stage })
        assertNull(store.get("c")!!.error)
        assertEquals(setOf("a", "c"), seen.toSet())
    }

    @Test fun removeForgetsJobAndFiles() {
        val root = tmp()
        val store = JobStore(root)
        store.put(job("a", Stage.DONE))
        File(store.dir("a"), "ko.srt").writeText("1")
        store.remove("a")
        assertNull(store.get("a"))
        assertFalse(store.dir("a").exists())
        assertNull(JobStore(root).get("a"))
    }

    @Test fun keyIsStable() {
        assertEquals(keyOf("content://x/1"), keyOf("content://x/1"))
        assertEquals(16, keyOf("content://x/1").length)
        assertFalse(keyOf("content://x/1") == keyOf("content://x/2"))
    }
}
