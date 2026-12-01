package dev.openstream.subtitles

import org.junit.Assert.assertEquals
import org.junit.Test

class SrtTest {
    @Test fun writesNumberedBlocksAndLeavesBlankOnesOut() {
        assertEquals(
            "1\n00:00:01,000 --> 00:00:02,500\n타이거스 역전!\n\n2\n01:02:03,004 --> 01:02:04,000\n좋은 타구\n",
            writeSrt(listOf(Cue(1000, 2500, "타이거스 역전!"), Cue(2000, 2400, " "), Cue(3723004, 3724000, "좋은 타구"))),
        )
    }

    @Test fun nothingToWrite() {
        assertEquals("", writeSrt(emptyList()))
    }
}
