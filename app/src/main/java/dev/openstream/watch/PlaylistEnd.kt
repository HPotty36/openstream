package dev.openstream.watch

import dev.openstream.library.PlaylistProgress
import dev.openstream.platform.StreamItem

/** How long the next video of a playlist waits before it plays by itself. */
internal const val COUNTDOWN_SECONDS = 5

/** Videos in a row that could not play before the playlist stops passing over them by itself. */
private const val SKIPS_IN_A_ROW = 3

/**
 * What follows the end of a video in a playlist: the [progress] to record (null keeps what is there),
 * the card to show, and whether the next one plays by itself after the countdown.
 */
internal data class EndStep(val progress: PlaylistProgress?, val upNext: UpNext?, val countdown: Boolean)

/**
 * [current] at [index] ended, or [failed] to play. A failed video is passed over like a watched one, but it
 * never makes the playlist seen to the end, and after three in a row (the network or the server, more likely
 * than the videos) the next one waits for a tap.
 */
internal fun endStep(index: Int, current: StreamItem, next: StreamItem?, failed: Boolean, failuresInARow: Int, autoplay: Boolean): EndStep {
    if (next == null) {
        return if (failed) EndStep(null, null, countdown = false)
        else EndStep(PlaylistProgress(current.id, index, finished = true), UpNext.End, countdown = false)
    }
    val countdown = autoplay && failuresInARow < SKIPS_IN_A_ROW
    return EndStep(PlaylistProgress(next.id, index + 1), UpNext.Next(next, if (countdown) COUNTDOWN_SECONDS else null), countdown)
}
