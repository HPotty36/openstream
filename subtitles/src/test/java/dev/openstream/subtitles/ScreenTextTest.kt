package dev.openstream.subtitles

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun line(ja: String, ko: String = "ko:$ja") = ScreenLine(ja, ko)
private fun frame(atMs: Long, vararg ja: String) = ScreenFrame(atMs, ja.map { line(it) })

/** A video whose picture at each step is one byte: equal bytes are the same picture. */
private class FakeFrames(private val pictures: List<Int?>, private val stepMs: Long = 3000) : Frames {
    override val durationMs = pictures.size * stepMs
    var closed = false
    override fun at(ms: Long): Picture? = pictures[(ms / stepMs).toInt()]?.let { Picture(byteArrayOf(it.toByte()), ByteArray(4) { _ -> (it * 40).toByte() }) }
    override fun close() { closed = true }
}

class ScreenTextTest {
    // One caption seen in three pictures in a row is one subtitle, not three.
    @Test fun aCaptionThatStaysIsOneCue() {
        val cues = screenCues(listOf(frame(0, "速報"), frame(3000, "速報"), frame(6000)))
        assertEquals(listOf(Cue(0, 6000, "ko:速報")), cues)
    }

    @Test fun aCaptionThatStaysLongIsTakenDownOnceRead() {
        val cues = screenCues((0L until 10).map { frame(it * 3000, "タイトル") })
        assertEquals(listOf(Cue(0, 7000, "ko:タイトル")), cues)
    }

    // Reading the same caption a little differently in one picture must not show it a second time.
    @Test fun aCaptionMissedInOnePictureGoesOn() {
        val cues = screenCues(listOf(frame(0, "速報"), frame(3000), frame(6000, "速報"), frame(9000)), longestMs = 60000)
        assertEquals(listOf(Cue(0, 9000, "ko:速報")), cues)
    }

    @Test fun spacesInACaptionDoNotMakeItAnother() {
        val cues = screenCues(listOf(frame(0, "本日の スタメン"), frame(3000, "本日のスタメン")))
        assertEquals(1, cues.size)
    }

    // A score line or a name plate comes and goes all game; once is enough.
    @Test fun aCaptionBackWithinAMinuteIsNotShownAgain() {
        val cues = screenCues(listOf(frame(0, "佐藤"), frame(3000), frame(6000), frame(9000), frame(30000, "佐藤"), frame(120000, "佐藤")))
        assertEquals(listOf(0L, 120000L), cues.map { it.startMs })
    }

    @Test fun captionsUpTogetherShareACueLineByLine() {
        val cues = screenCues(listOf(frame(0, "一"), frame(3000, "一", "二"), frame(6000, "二"), frame(9000)))
        assertEquals(
            listOf(Cue(0, 3000, "ko:一"), Cue(3000, 6000, "ko:一\nko:二"), Cue(6000, 9000, "ko:二")),
            cues,
        )
    }

    @Test fun aCaptionWithNoKoreanIsLeftOut() {
        assertTrue(screenCues(listOf(ScreenFrame(0, listOf(ScreenLine("速報", " "))))).isEmpty())
    }

    @Test fun screenCuesGoToTheTopOfThePicture() {
        val srt = writeSrt(listOf(Cue(1000, 2000, "말")), top = listOf(Cue(0, 3000, "화면")))
        assertEquals(
            "1\n00:00:00,000 --> 00:00:03,000\n{\\an8}화면\n\n2\n00:00:01,000 --> 00:00:02,000\n말\n",
            srt,
        )
    }

    @Test fun whatWasReadSurvivesBeingSaved() {
        val read = ScreenText(doneMs = 6000, complete = true, frames = listOf(frame(0, "速報"), frame(3000)))
        assertEquals(read, screenTextOf(read.toJson()))
    }

    @Test fun everyPictureIsReadInBatches() = runBlocking {
        val asked = mutableListOf<Int>()
        val frames = FakeFrames(listOf(1, 2, 3, 4, 5))
        val read = readScreen(frames, ScreenText(), { pictures, _ -> asked += pictures.size; pictures.map { listOf(line("p${it[0]}")) } }, {}, batch = 2)
        assertEquals(listOf(2, 2, 1), asked)
        assertTrue(read.complete)
        assertEquals(listOf(0L, 3000L, 6000L, 9000L, 12000L), read.frames.map { it.atMs })
        assertEquals(listOf("p1", "p2", "p3", "p4", "p5"), read.frames.map { it.lines.single().ja })
    }

    // A still picture costs the same to read every time, and says the same.
    @Test fun aPictureThatDidNotChangeIsNotSentAgain() = runBlocking {
        val sent = mutableListOf<Int>()
        val read = readScreen(
            FakeFrames(listOf(1, 1, 1, 2, 2)), ScreenText(),
            { pictures, _ -> sent += pictures.map { it[0].toInt() }; pictures.map { listOf(line("p${it[0]}")) } }, {}, batch = 8,
        )
        assertEquals(listOf(1, 2), sent)
        assertEquals(listOf("p1", "p1", "p1", "p2", "p2"), read.frames.map { it.lines.single().ja })
    }

    @Test fun theReaderIsToldWhatWasOnScreenJustBefore() = runBlocking {
        val before = mutableListOf<List<String>>()
        readScreen(FakeFrames(listOf(1, 2, 3)), ScreenText(), { pictures, was -> before += was.map { it.ja }; pictures.map { listOf(line("p${it[0]}")) } }, {}, batch = 2)
        assertEquals(listOf(emptyList(), listOf("p2")), before)
    }

    @Test fun readingGoesOnFromWhereItStopped() = runBlocking {
        val sent = mutableListOf<Int>()
        val saved = mutableListOf<ScreenText>()
        val read = readScreen(
            FakeFrames(listOf(1, 2, 3, 4)), ScreenText(doneMs = 6000, frames = listOf(frame(0, "a"), frame(3000, "b"))),
            { pictures, _ -> sent += pictures.map { it[0].toInt() }; pictures.map { emptyList() } }, { saved += it }, batch = 1,
        )
        assertEquals(listOf(3, 4), sent)
        assertEquals(4, read.frames.size)
        assertEquals(listOf(9000L, 12000L), saved.map { it.doneMs })
        assertFalse(saved.first().complete)
    }

    // The model now and then answers for fewer pictures than it was sent.
    @Test fun anAnswerForTheWrongNumberOfPicturesIsAskedAgainInHalves() = runBlocking {
        val asked = mutableListOf<Int>()
        val read = readScreen(
            FakeFrames(listOf(1, 2, 3, 4)), ScreenText(),
            { pictures, _ -> asked += pictures.size; if (pictures.size == 4) emptyList() else pictures.map { listOf(line("p${it[0]}")) } }, {}, batch = 4,
        )
        assertEquals(listOf(4, 2, 2), asked)
        assertEquals(listOf("p1", "p2", "p3", "p4"), read.frames.map { it.lines.single().ja })
    }

    @Test fun aPictureThatCannotBeTakenIsReadAsEmpty() = runBlocking {
        val read = readScreen(FakeFrames(listOf(1, null, 3)), ScreenText(), { pictures, _ -> pictures.map { listOf(line("p${it[0]}")) } }, {})
        assertEquals(listOf(1, 0, 1), read.frames.map { it.lines.size })
    }

    // Videos with a narrator often print what is being said; the speech already has its subtitle.
    @Test fun aCaptionThatWritesOutWhatIsSaidIsLeftToTheSpeech() {
        val said = listOf(JaLine(9000, 14000, "ところがここに来て新たな動きがあった"), JaLine(14000, 18000, "MLBコミッショナーの解任が決まり"))
        val frames = listOf(frame(12000, "ところが、ここに来て新たな動きがあった。", "イメージ出典：MLBより引用"))
        assertEquals(listOf("イメージ出典：MLBより引用"), withoutSpoken(frames, said).single().lines.map { it.ja })
    }

    // The recogniser writes some words with other kanji; most of the caption still matches.
    @Test fun aCaptionHeardWithAFewWrongCharactersIsStillTheSpeech() {
        val said = listOf(JaLine(0, 5000, "新コミッショナーはロックアウトの撤廃を先言すると同時に"))
        assertTrue(withoutSpoken(listOf(frame(3000, "新コミッショナーはロックアウトの撤廃を宣言すると同時に、")), said).single().lines.isEmpty())
    }

    @Test fun aCaptionSaidAMinuteAgoIsKept() {
        val said = listOf(JaLine(0, 5000, "本日のスタメンを発表します"))
        assertEquals(1, withoutSpoken(listOf(frame(66000, "本日のスタメンを発表します")), said).single().lines.size)
    }

    @Test fun aCaptionThatOnlySharesAWordWithTheSpeechIsKept() {
        val said = listOf(JaLine(0, 5000, "大谷が打席に入ります"))
        assertEquals(1, withoutSpoken(listOf(frame(3000, "大谷翔平 今季成績 打率3割1分 本塁打54")), said).single().lines.size)
    }

    // 4x2 pixels in 2x1 cells: the left half white, the right half mid grey.
    @Test fun aThumbIsTheBrightnessOfEachCell() {
        val white = 0xFFFFFFFF.toInt()
        val grey = 0xFF808080.toInt()
        val pixels = intArrayOf(white, white, grey, grey, white, white, grey, grey)
        assertEquals(listOf(255, 128), greyCells(pixels, 4, 2, cols = 2, rows = 1).map { it.toInt() and 0xFF })
    }

    @Test fun aCaptionComingUpOnAStillPictureMakesItAnotherPicture() {
        val still = ByteArray(32 * 18) { 100 }
        val noisy = ByteArray(32 * 18) { (100 + it % 5).toByte() }
        val captioned = still.copyOf().also { for (i in 32 * 15 + 8 until 32 * 15 + 24) it[i] = (180).toByte() }
        assertTrue(samePicture(still, noisy))
        assertFalse(samePicture(still, captioned))
    }

    @Test fun theVideoIsClosedWhenReadingFails() {
        val frames = FakeFrames(listOf(1))
        runCatching { runBlocking { readScreen(frames, ScreenText(), { _, _ -> throw TranslationException("x") }, {}) } }
        assertTrue(frames.closed)
    }
}
