package dev.openstream.watch

import org.junit.Assert.assertEquals
import org.junit.Test

class SeekTapsTest {
    private val taps = SeekTaps()

    @Test fun oneTapShowsOrHidesTheButtons() {
        assertEquals(Tap.Toggle, taps.tap(right = true, at = 1_000))
        assertEquals(Tap.Toggle, taps.tap(right = true, at = 5_000))
    }

    // The first tap has already shown the buttons by the time the second one comes, so the second takes that back.
    @Test fun aSecondTapRightAfterOnTheSameSideSeeks() {
        taps.tap(right = true, at = 1_000)
        assertEquals(Tap.Seek(forward = true, seconds = 10, undoToggle = true), taps.tap(right = true, at = 1_200))
    }

    @Test fun theLeftSideSeeksBack() {
        taps.tap(right = false, at = 1_000)
        assertEquals(Tap.Seek(forward = false, seconds = 10, undoToggle = true), taps.tap(right = false, at = 1_150))
    }

    @Test fun moreTapsWhileSeekingGoOnAndCountUp() {
        taps.tap(right = true, at = 1_000)
        taps.tap(right = true, at = 1_200)
        assertEquals(Tap.Seek(forward = true, seconds = 20, undoToggle = false), taps.tap(right = true, at = 1_600))
        assertEquals(Tap.Seek(forward = true, seconds = 30, undoToggle = false), taps.tap(right = true, at = 2_100))
    }

    @Test fun aTapLongAfterASeekIsAnOrdinaryTapAgain() {
        taps.tap(right = true, at = 1_000)
        taps.tap(right = true, at = 1_200)
        assertEquals(Tap.Toggle, taps.tap(right = true, at = 3_000))
        assertEquals(Tap.Seek(forward = true, seconds = 10, undoToggle = true), taps.tap(right = true, at = 3_200))
    }

    @Test fun twoQuickTapsOnDifferentSidesDoNotSeek() {
        taps.tap(right = false, at = 1_000)
        assertEquals(Tap.Toggle, taps.tap(right = true, at = 1_200))
    }

    @Test fun aTapOnTheOtherSideWhileSeekingStartsOver() {
        taps.tap(right = true, at = 1_000)
        taps.tap(right = true, at = 1_200)
        assertEquals(Tap.Toggle, taps.tap(right = false, at = 1_500))
        assertEquals(Tap.Seek(forward = false, seconds = 10, undoToggle = true), taps.tap(right = false, at = 1_700))
    }
}
