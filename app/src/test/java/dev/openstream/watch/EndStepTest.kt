package dev.openstream.watch

import dev.openstream.library.PlaylistProgress
import dev.openstream.platform.Channel
import dev.openstream.platform.ItemKind
import dev.openstream.platform.PlatformId
import dev.openstream.platform.StreamItem
import org.junit.Assert.assertEquals
import org.junit.Test

class EndStepTest {
    private val channel = Channel(PlatformId.CHZZK, "c", "c")
    private fun video(n: Int) = StreamItem(PlatformId.CHZZK, "video:$n", ItemKind.VIDEO, "v$n", channel)

    @Test fun aWatchedVideoCountsDownToTheNext() {
        assertEquals(
            EndStep(PlaylistProgress("video:2", 1), UpNext.Next(video(2), 5), countdown = true),
            endStep(index = 0, current = video(1), next = video(2), failed = false, failuresInARow = 0, autoplay = true),
        )
        assertEquals(
            EndStep(PlaylistProgress("video:2", 1), UpNext.Next(video(2), null), countdown = false),
            endStep(index = 0, current = video(1), next = video(2), failed = false, failuresInARow = 0, autoplay = false),
        )
    }

    @Test fun theLastWatchedVideoFinishesThePlaylist() {
        assertEquals(
            EndStep(PlaylistProgress("video:3", 2, finished = true), UpNext.End, countdown = false),
            endStep(index = 2, current = video(3), next = null, failed = false, failuresInARow = 0, autoplay = true),
        )
    }

    // A video that could not play is passed over, but it never makes the playlist "seen".
    @Test fun aFailedLastVideoDoesNotFinishThePlaylist() {
        assertEquals(EndStep(null, null, countdown = false), endStep(2, video(3), null, failed = true, failuresInARow = 1, autoplay = true))
    }

    // Three in a row that cannot play is the server or the network, not the videos: stop and wait for a tap.
    @Test fun stopsSkippingAfterThreeFailuresInARow() {
        assertEquals(true, endStep(0, video(1), video(2), failed = true, failuresInARow = 2, autoplay = true).countdown)
        assertEquals(
            EndStep(PlaylistProgress("video:2", 1), UpNext.Next(video(2), null), countdown = false),
            endStep(0, video(1), video(2), failed = true, failuresInARow = 3, autoplay = true),
        )
    }
}
