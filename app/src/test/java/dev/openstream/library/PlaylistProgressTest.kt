package dev.openstream.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistProgressTest {
    private val ids = listOf("a", "b", "c")

    @Test fun resumesWhereTheRecordedVideoIsNow() {
        assertEquals(0, resumeIndex(ids, null))
        assertEquals(1, resumeIndex(ids, PlaylistProgress("b", 1)))
        // Something was added above it.
        assertEquals(2, resumeIndex(listOf("x", "a", "b", "c"), PlaylistProgress("b", 1)))
    }

    @Test fun fallsBackToTheRecordedPlaceThenTheStart() {
        assertEquals(1, resumeIndex(listOf("a", "c"), PlaylistProgress("b", 1)))
        assertEquals(0, resumeIndex(listOf("a"), PlaylistProgress("b", 5)))
    }

    @Test fun aFinishedPlaylistStartsOver() {
        assertEquals(0, resumeIndex(ids, PlaylistProgress("c", 2, finished = true)))
    }

    @Test fun labels() {
        assertEquals("재생", playLabel(null))
        assertEquals("이어보기 · 2번째", playLabel(PlaylistProgress("b", 1)))
        assertEquals("처음부터 재생", playLabel(PlaylistProgress("c", 2, finished = true)))
        assertEquals("영상 25개", progressLabel(null, 25))
        assertNull(progressLabel(null, null))
        assertEquals("3/25", progressLabel(PlaylistProgress("c", 2), 25))
        assertEquals("3번째", progressLabel(PlaylistProgress("c", 2), null))
        assertEquals("다 봄", progressLabel(PlaylistProgress("c", 2, finished = true), 25))
    }
}
