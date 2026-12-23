package dev.openstream.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinesTest {
    private fun toks(text: String, from: Double, step: Double) = text.mapIndexed { i, c -> TimedToken("$c", from + i * step) }

    @Test fun breaksAtAPause() {
        val lines = splitLines(toks("タイガース", 0.0, 0.1) + toks("逆転です", 1.5, 0.1), endSec = 2.0)
        assertEquals(listOf("タイガース", "逆転です"), lines.map { it.text })
        assertEquals(JaLine(0, 1000, "タイガース"), lines[0])
        assertEquals(1500L, lines[1].startMs)
        assertEquals(2500L, lines[1].endMs)
    }

    // Seen on the phone: the first and last sounds of a stretch come timed apart from the rest, and a pause cut them
    // off ("逆転" + "先" | "発の伊藤が…まし" | "た"), so they went into the neighbouring lines or were lost.
    @Test fun aPauseNeverCutsAScrapOffEitherEnd() {
        val tokens = toks("先", 0.0, 0.1) + toks("発の伊藤がはじき返していきまし", 0.7, 0.1) + toks("た", 3.0, 0.1)
        assertEquals(listOf("先発の伊藤がはじき返していきました"), splitLines(tokens, endSec = 3.5).map { it.text })
    }

    // Seen on the phone: the recogniser timed the first sound of a stretch at its very start, seconds before the rest
    // ("今" … 6 s … "シーズン初ヒット…"), so the line went up early and was cut into scraps to fit 7 seconds.
    @Test fun aFirstSoundTimedApartMovesToTheRest() {
        val tokens = toks("今", 0.0, 0.1) + toks("シーズン初ヒットプロ初ヒットが西舘に出ました", 6.0, 0.2)
        val lines = splitLines(tokens, endSec = 11.0)
        assertEquals(listOf("今シーズン初ヒットプロ初ヒットが西舘に出ました"), lines.map { it.text })
        assertEquals(5850L, lines[0].startMs)
    }

    @Test fun aLastSoundTimedApartMovesToTheRest() {
        val tokens = toks("見事にランナーを進めることができまし", 0.0, 0.2) + toks("た", 7.0, 0.1)
        assertEquals(listOf("見事にランナーを進めることができました"), splitLines(tokens, endSec = 7.5).map { it.text })
    }

    // Seen on the phone: "…ピッチャーの西舘になり" + "ました", and "これは" + "高橋遥人が…", each three characters apart.
    @Test fun threeSoundsTimedApartMoveToTheRestToo() {
        val tail = toks("ピッチャーの西舘になり", 0.0, 0.2) + toks("ました", 3.0, 0.1)
        assertEquals(listOf("ピッチャーの西舘になりました"), splitLines(tail, endSec = 3.5).map { it.text })
        val head = toks("これは", 0.0, 0.1) + toks("高橋遥人がセンターの前", 1.0, 0.2)
        assertEquals(listOf("これは高橋遥人がセンターの前"), splitLines(head, endSec = 3.5).map { it.text })
    }

    // Seen on the phone: one "あ" heard at the start of four seconds of crowd noise stayed up until the noise ended,
    // touched the next line and was joined to it, so "佐野の打球は…" went up 3.8 s before it was said.
    @Test fun theLastLineOfAStretchEndsSoonAfterItsLastSound() {
        assertEquals(listOf(JaLine(0, 1000, "あ")), splitLines(toks("あ", 0.0, 0.1), endSec = 3.7))
        assertEquals(listOf(JaLine(0, 1100, "高橋が打った")), splitLines(toks("高橋が打った", 0.0, 0.1), endSec = 6.0))
    }

    // Seen on the PC run: a shouted "ゲーームセット" and "ストラーイク" have a pause inside the word, and the lines came
    // out "…抑えてゲー" + "ムセット" and "空振り二ス" + "トライク".
    @Test fun aPauseInsideAWordDoesNotStartALine() {
        val game = toks("松本剛が抑えてゲー", 0.0, 0.1) + toks("ムセット", 1.6, 0.1)
        assertEquals(listOf("松本剛が抑えてゲームセット"), splitLines(game, endSec = 3.0).map { it.text })
        val strike = toks("空振り二ス", 0.0, 0.1) + toks("トライク", 1.2, 0.1)
        assertEquals(listOf("空振り二ストライク"), splitLines(strike, endSec = 3.0).map { it.text })
        val small = toks("しっかりと振", 0.0, 0.1) + toks("って", 1.3, 0.1) + toks("いきました", 1.5, 0.1)
        assertEquals(listOf("しっかりと振っていきました"), splitLines(small, endSec = 3.0).map { it.text })
    }

    @Test fun aLongPauseStartsALineEvenBetweenTwoKatakanaWords() {
        val tokens = toks("ストライク", 0.0, 0.1) + toks("バッターアウト", 2.5, 0.1)
        assertEquals(listOf("ストライク", "バッターアウト"), splitLines(tokens, endSec = 4.0).map { it.text })
    }

    @Test fun aLongLineIsCutInTwo() {
        assertEquals(listOf(15, 15), splitLines(toks("あ".repeat(30), 0.0, 0.1), 3.0).map { it.text.length })
        assertEquals(listOf(24), splitLines(toks("あ".repeat(24), 0.0, 0.1), 3.0).map { it.text.length })
    }

    // Seen on the phone: cut at exactly 24 characters, lines read "…スタートを切れま" + "せんでした…" and "…打った戸" + "郷ツーベース…".
    @Test fun aLongLineIsCutWhereAWordEnds() {
        val lines = splitLines(toks("三遊間のゴロ抜けたただランナーがスタートを切れませんでしたワンアウトランナー二塁一塁", 0.0, 0.1), 5.0)
        assertEquals(listOf("三遊間のゴロ抜けたただランナーが", "スタートを切れませんでした", "ワンアウトランナー二塁一塁"), lines.map { it.text })
        val toGo = splitLines(toks("フェアですワンバウンドして打った戸郷ツーベースヒット両手でガッツポーズです", 0.0, 0.29), 11.0)
        assertEquals(listOf("フェアですワンバウンドして打った", "戸郷ツーベースヒット両手でガッツポーズです"), toGo.map { it.text })
    }

    @Test fun aLineNeverStartsWithASoundThatEndsAWord() {
        val lines = splitLines(toks("なかなかサインが決まらないシーンもありましたがピッチャー返しになって", 0.0, 0.2), 7.0)
        assertTrue(lines.size > 1)
        assertTrue(lines.none { it.text.first() in "ッャュョーン" })
        assertTrue(lines.all { it.text.length <= 24 })
    }

    @Test fun neverLongerThan7Seconds() {
        val lines = splitLines(toks("あ".repeat(20), 0.0, 0.45), 9.0)
        assertTrue(lines.size > 1)
        assertTrue(lines.all { it.endMs - it.startMs <= 7000 })
    }

    @Test fun fragmentsJoinOrGo() {
        val lines = listOf(JaLine(0, 900, "これ"), JaLine(1200, 3000, "高橋遥人が打った"), JaLine(9000, 9500, "返し"))
        assertEquals(listOf(JaLine(0, 3000, "これ高橋遥人が打った")), dropFragments(lines))
    }

    // Seen on the phone: "…戸郷です" + "な" (the start of なかなか) came out 7.5 s long.
    @Test fun aFragmentNeverStretchesALinePastSevenSeconds() {
        val before = listOf(JaLine(0, 6800, "青森弘前の地で見せました"), JaLine(6900, 7500, "な"))
        assertEquals(listOf(before[0]), dropFragments(before))
        val after = listOf(JaLine(1000, 1400, "な"), JaLine(1500, 8200, "かなかサインが決まらない"))
        assertEquals(listOf(after[1]), dropFragments(after))
    }

    // Seen on the phone: timed right, "逆転" on its own ended 0.6 s before the next line and was dropped.
    @Test fun aWordOnItsOwnJoinsALineUpToASecondAway() {
        val lines = listOf(JaLine(32_250, 33_130, "逆転"), JaLine(33_740, 37_740, "先発の伊藤がはじき返していきました"))
        assertEquals(listOf(JaLine(32_250, 37_740, "逆転先発の伊藤がはじき返していきました")), dropFragments(lines))
    }

    // Seen on the PC run: a stretch cut inside a word left "…今シ" and "ョート" as two lines.
    @Test fun aLineThatStartsInsideAWordJoinsTheOneBefore() {
        val lines = listOf(JaLine(0, 2000, "この打球は今シ"), JaLine(2500, 3500, "ョートへ"), JaLine(9000, 10_000, "ッと上がる"))
        assertEquals(listOf(JaLine(0, 3500, "この打球は今ショートへ"), lines[2]), dropFragments(lines))
    }

    @Test fun missedSpan() {
        assertTrue(isMissed(20.1, "これ"))
        assertFalse(isMissed(4.0, ""))
        assertFalse(isMissed(8.0, "タイガース逆転"))
    }

    @Test fun shortUtteranceWithLateTailPullsTailBackInsteadOfShiftingHead() {
        val tokens = listOf(
            TimedToken("三", 0.0),
            TimedToken("振", 0.1),
            TimedToken("し", 0.2),
            TimedToken("た", 5.0),
        )
        val lines = splitLines(tokens, endSec = 5.5)
        assertEquals(listOf("三振した"), lines.map { it.text })
        assertEquals(0L, lines[0].startMs)
        assertTrue("endMs should be pulled near 0.35s, was ${lines[0].endMs}", lines[0].endMs <= 1500L)
    }

    @Test fun punctuationDoesNotCountAgainstLineCharacterLimit() {
        val tokens = toks("あ、い、う、え、お、か、き、く、け、こ、さ、し、す、せ、そ、", 0.0, 0.1)
        val lines = splitLines(tokens, endSec = 4.0)
        assertEquals(1, lines.size)
    }
}
