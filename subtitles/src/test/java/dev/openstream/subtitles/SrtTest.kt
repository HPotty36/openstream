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

    // A line's own times are when it is said; a subtitle has to stay up long enough to be read.
    @Test fun aCueStaysUpLongEnoughToRead() {
        // 24 characters at 12 a second, and half a second to find the line.
        val line = "한 점 차 리드 지켰다 ".repeat(3)
        assertEquals(24, line.count { !it.isWhitespace() })
        assertEquals(listOf(Cue(1000, 3500, line)), linger(listOf(Cue(1000, 2200, line))))
        assertEquals(listOf(Cue(1000, 2200, "삼진")), linger(listOf(Cue(1000, 1400, "삼진"))))
    }

    @Test fun aCueThatIsAlreadyLongEnoughIsLeftAlone() {
        assertEquals(listOf(Cue(1000, 5000, "삼진입니다")), linger(listOf(Cue(1000, 5000, "삼진입니다"))))
    }

    @Test fun aCueNeverStaysUpIntoTheNextOne() {
        val cues = listOf(Cue(1000, 1400, "헛스윙 삼진입니다 152km"), Cue(1600, 3000, "어때"))
        assertEquals(listOf(Cue(1000, 1600, "헛스윙 삼진입니다 152km"), Cue(1600, 3000, "어때")), linger(cues))
    }

    // Seen on the phone: "2구 승부" stayed up until 24.15 while the next line came up at 23.99.
    @Test fun aCueThatRunsIntoTheNextOneIsCutThere() {
        val cues = listOf(Cue(19_670, 24_150, "2구 승부"), Cue(23_990, 27_280, "걷어 올린 타구가 높이 뜹니다"))
        assertEquals(23_990L, linger(cues)[0].endMs)
    }

    @Test fun aCueIsNeverKeptUpMoreThanTwoSecondsLonger() {
        val long = "가".repeat(60)
        assertEquals(3400L, linger(listOf(Cue(1000, 1400, long)))[0].endMs)
    }

    @Test fun nothingToWrite() {
        assertEquals("", writeSrt(emptyList()))
    }

    @Test fun writesAsciiDigitsUnderNonUsLocaleAndClampsNegativeTimes() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            assertEquals(
                "1\n00:00:00,000 --> 00:00:01,500\n첫 줄\n둘째 줄\n",
                writeSrt(listOf(Cue(-500, 1500, "첫 줄\n\n둘째 줄"))),
            )
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    @Test fun blankCuesDoNotCutPreviousCueShortInLinger() {
        val cues = listOf(Cue(1000, 1400, "삼진입니다"), Cue(1500, 1600, "   "), Cue(5000, 6000, "다음"))
        val result = linger(cues)
        assertEquals(2, result.size)
        assertEquals(2200L, result[0].endMs)
    }
}
