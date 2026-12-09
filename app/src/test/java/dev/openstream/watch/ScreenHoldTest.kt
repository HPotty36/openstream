package dev.openstream.watch

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenHoldTest {
    // Seen on the phone: turning it sideways locked the app in landscape, because Media3 reports the button state
    // the app sets as if it had been pressed.
    @Test fun theButtonStateTheAppSetsIsNotAPress() {
        assertNull(pressedHold(full = true, showingFullscreen = true))
        assertNull(pressedHold(full = false, showingFullscreen = false))
    }

    @Test fun aPressHoldsTheOtherWay() {
        assertEquals(Hold.LANDSCAPE, pressedHold(full = true, showingFullscreen = false))
        assertEquals(Hold.PORTRAIT, pressedHold(full = false, showingFullscreen = true))
    }

    @Test fun aHoldEndsOnceThePhoneIsTurnedThatWay() {
        assertNull(holdAfterTurn(Hold.LANDSCAPE, sideways = true, autoRotate = true))
        assertNull(holdAfterTurn(Hold.PORTRAIT, sideways = false, autoRotate = true))
    }

    @Test fun aHoldStaysWhileThePhoneIsHeldTheOtherWay() {
        assertEquals(Hold.LANDSCAPE, holdAfterTurn(Hold.LANDSCAPE, sideways = false, autoRotate = true))
        assertEquals(Hold.PORTRAIT, holdAfterTurn(Hold.PORTRAIT, sideways = true, autoRotate = true))
    }

    // With rotation locked, letting go of landscape would drop straight back to portrait.
    @Test fun aHoldStaysWithRotationLocked() {
        assertEquals(Hold.LANDSCAPE, holdAfterTurn(Hold.LANDSCAPE, sideways = true, autoRotate = false))
    }

    @Test fun readsThePhonesTurnFromTheSensorAngle() {
        assertEquals(false, phoneTurn(0))
        assertEquals(false, phoneTurn(350))
        assertEquals(false, phoneTurn(180))
        assertEquals(true, phoneTurn(90))
        assertEquals(true, phoneTurn(270))
        // Halfway, or lying flat: no answer, so a hold is not let go by accident.
        assertNull(phoneTurn(45))
        assertNull(phoneTurn(-1))
    }

    @Test fun eachHoldAsksForItsDirection() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, orientationOf(Hold.LANDSCAPE))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, orientationOf(Hold.PORTRAIT))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, orientationOf(null))
    }
}
