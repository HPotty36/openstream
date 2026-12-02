package dev.openstream.watch

import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import dev.openstream.settings.LeaveMode

/**
 * These settings with the picture on or off, and nothing else changed. With the screen off the phone slows the
 * decoder down; a picture nobody sees would then hold the sound up, so out of sight it is not decoded at all.
 */
fun TrackSelectionParameters.withPicture(shown: Boolean): TrackSelectionParameters =
    buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !shown).build()

/**
 * Whether the notification that keeps the app alive goes up when the player is no longer in front:
 * for the small window and for sound only, so the sound outlives a locked screen. Not when the setting is to stop.
 */
internal fun holdsOnWhenPaused(mode: LeaveMode): Boolean = mode != LeaveMode.PAUSE

/**
 * Whether the player stops once its screen is out of sight. [screenOn] is false when the phone was locked,
 * which is not leaving the app: then only the setting to stop stops it. With the screen on, the small window
 * was closed or refused, and the setting decides as it always did.
 */
internal fun pausesWhenStopped(mode: LeaveMode, screenOn: Boolean): Boolean = when (mode) {
    LeaveMode.AUDIO -> false
    LeaveMode.PIP -> screenOn
    LeaveMode.PAUSE -> true
}
