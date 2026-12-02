package dev.openstream.watch

import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import org.junit.Assert.assertEquals
import org.junit.Test

class PictureOffTest {
    private val chosen = TrackSelectionParameters.DEFAULT.buildUpon().setForceHighestSupportedBitrate(true).build()

    // Out of sight the picture is not decoded at all, so a slow decoder with the screen off cannot hold the sound up.
    @Test fun outOfSightThePictureIsOff() {
        assertEquals(true, C.TRACK_TYPE_VIDEO in chosen.withPicture(false).disabledTrackTypes)
    }

    // Back in sight the picture returns, and the quality picked before is still the one in force.
    @Test fun backInSightThePictureReturnsAtTheSameQuality() {
        val back = chosen.withPicture(false).withPicture(true)
        assertEquals(false, C.TRACK_TYPE_VIDEO in back.disabledTrackTypes)
        assertEquals(true, back.forceHighestSupportedBitrate)
        assertEquals(chosen, back)
    }
}
