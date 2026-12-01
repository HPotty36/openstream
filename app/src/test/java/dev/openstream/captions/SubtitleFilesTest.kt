package dev.openstream.captions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleFilesTest {
    @Test fun namesTheSrtAfterTheVideo() {
        assertEquals("경기.srt", srtName("경기.mp4", emptySet()))
        assertEquals("경기.ko.srt", srtName("경기.mp4", setOf("경기.srt")))
        assertNull(srtName("경기.mp4", setOf("경기.srt", "경기.ko.srt")))
    }

    @Test fun keepsDotsInsideTheName() {
        assertEquals("2026.05.01 한신.srt", srtName("2026.05.01 한신.mp4", emptySet()))
        assertEquals("경기.srt", srtName("경기", emptySet()))
    }
}
