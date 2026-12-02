package dev.openstream.watch

import dev.openstream.settings.LeaveMode
import org.junit.Assert.assertEquals
import org.junit.Test

class LeavingTest {
    // Locking the phone is not leaving the app: the sound goes on unless the setting says to stop.
    @Test fun lockingKeepsTheSoundUnlessStopIsChosen() {
        assertEquals(false, pausesWhenStopped(LeaveMode.PIP, screenOn = false))
        assertEquals(false, pausesWhenStopped(LeaveMode.AUDIO, screenOn = false))
        assertEquals(true, pausesWhenStopped(LeaveMode.PAUSE, screenOn = false))
    }

    // Out of sight with the screen on: the small window was closed or refused, so the setting decides as before.
    @Test fun leavingWithTheScreenOnFollowsTheSetting() {
        assertEquals(true, pausesWhenStopped(LeaveMode.PIP, screenOn = true))
        assertEquals(false, pausesWhenStopped(LeaveMode.AUDIO, screenOn = true))
        assertEquals(true, pausesWhenStopped(LeaveMode.PAUSE, screenOn = true))
    }

    // The notification that keeps the app alive goes up as soon as the player is no longer in front, before the screen can lock.
    @Test fun theNotificationGoesUpUnlessStopIsChosen() {
        assertEquals(true, holdsOnWhenPaused(LeaveMode.PIP))
        assertEquals(true, holdsOnWhenPaused(LeaveMode.AUDIO))
        assertEquals(false, holdsOnWhenPaused(LeaveMode.PAUSE))
    }
}
