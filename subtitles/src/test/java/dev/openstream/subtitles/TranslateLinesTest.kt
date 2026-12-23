package dev.openstream.subtitles

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateLinesTest {
    private val lines = (0 until 85).map { JaLine(it * 1000L, it * 1000L + 900, "l$it") }

    @Test fun batchesWithContext() = runBlocking {
        val calls = mutableListOf<Pair<List<String>, List<String>>>()
        translateLines(lines, { l, b -> calls += l to b; l.map { "ko-$it" } })
        assertEquals(listOf(40, 40, 5), calls.map { it.first.size })
        assertEquals(listOf("l35", "l36", "l37", "l38", "l39"), calls[1].second)
        assertEquals(emptyList<String>(), calls[0].second)
    }

    @Test fun blankAnswersAreLeftOut() = runBlocking {
        val cues = translateLines(listOf(JaLine(0, 1000, "あ"), JaLine(1000, 2000, "こ")), { _, _ -> listOf("가", "") })
        assertEquals(listOf(Cue(0, 1000, "가")), cues)
    }

    @Test fun noLinesNoCalls() = runBlocking {
        var called = false
        assertTrue(translateLines(emptyList(), { _, _ -> called = true; emptyList() }).isEmpty())
        assertFalse(called)
    }

    // Seen on the phone: with 40 lines of broken-up speech the model sometimes merges two of them.
    @Test fun aBatchWithTheWrongCountIsTriedAgainInHalves() = runBlocking {
        val sizes = mutableListOf<Int>()
        val done = mutableListOf<Int>()
        val cues = translateLines(
            lines.take(40),
            { l, _ -> sizes += l.size; if (l.size > 10) l.drop(1).map { "x" } else l.map { "ko-$it" } },
            onBatch = { done += it },
        )
        assertEquals(lines.take(40).map { "ko-${it.text}" }, cues.map { it.text })
        assertEquals(listOf(40, 20, 10, 10, 20, 10, 10), sizes)
        assertEquals(listOf(10, 20, 30, 40), done)
    }

    // Seen on the phone: asked again after a wrong count, the model sent 20 lines back as tidied-up Japanese.
    @Test fun aBatchAnsweredInJapaneseIsTriedAgainInHalves() = runBlocking {
        var first = true
        val cues = translateLines(lines.take(4), { l, _ -> if (first) { first = false; l.map { "ジャパニーズ" } } else l.map { "ko-$it" } })
        assertEquals(lines.take(4).map { "ko-${it.text}" }, cues.map { it.text })
    }

    @Test fun aLineThatStaysJapaneseIsLeftOut() = runBlocking {
        val ja = listOf(JaLine(0, 1000, "あ"), JaLine(1000, 2000, "こ"), JaLine(2000, 3000, "青森・弘前"))
        val cues = translateLines(ja, { l, _ -> l.map { mapOf("あ" to "あっ", "こ" to "이", "青森・弘前" to "아오모리・히로사키")[it]!! } })
        assertEquals(listOf(Cue(1000, 2000, "이"), Cue(2000, 3000, "아오모리・히로사키")), cues)
    }

    @Test fun aSingleLineAnsweredInPiecesIsJoined() = runBlocking {
        assertEquals(listOf(Cue(0, 1, "가 나")), translateLines(listOf(JaLine(0, 1, "あ")), { _, _ -> listOf("가", "나") }))
        assertTrue(translateLines(listOf(JaLine(0, 1, "あ")), { _, _ -> emptyList() }).isEmpty())
    }

    @Test fun kanjiOnlyUntranslatedReplyIsRejected() = runBlocking {
        val ja = listOf(JaLine(0, 1000, "高橋遥人"))
        assertTrue(translateLines(ja, { _, _ -> listOf("高橋遥人") }).isEmpty())
    }

    @Test fun singleBadLineInBatchRetriesOnlyThatLine() = runBlocking {
        val ja = listOf(
            JaLine(0, 1000, "一"),
            JaLine(1000, 2000, "二"),
            JaLine(2000, 3000, "三"),
            JaLine(3000, 4000, "四"),
        )
        val calls = mutableListOf<List<String>>()
        val cues = translateLines(ja, { l, _ ->
            calls += l
            if (calls.size == 1) listOf("하나", "ジャパニーズ", "셋", "넷")
            else l.map { "둘" }
        })
        assertEquals(listOf("하나", "둘", "셋", "넷"), cues.map { it.text })
        assertEquals(listOf(listOf("一", "二", "三", "四"), listOf("二")), calls)
    }
}
