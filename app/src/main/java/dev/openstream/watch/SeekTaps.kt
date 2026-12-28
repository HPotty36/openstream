package dev.openstream.watch

import android.annotation.SuppressLint
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

/** What a tap on the picture does. */
sealed interface Tap {
    /** Shows or hides the player's buttons. */
    data object Toggle : Tap

    /**
     * Moves ten seconds on or back. [seconds] is how far this run of taps has moved in all, for showing.
     * [undoToggle]: the tap before this one showed or hid the buttons, which this one takes back.
     */
    data class Seek(val forward: Boolean, val seconds: Int, val undoToggle: Boolean) : Tap
}

private const val STEP_SECONDS = 10
/** Two taps this close together are a double tap. */
private const val DOUBLE_MS = 300L
/** Once seeking, a further tap this soon after the last goes on seeking. */
private const val MORE_MS = 600L

/**
 * Tells one tap from two, the way YouTube's player does: two quick taps on the same half seek ten seconds that way,
 * and each further quick tap ten more. The first tap of a pair cannot wait to see whether a second follows, or the
 * buttons would come up late every time; it acts at once and the second takes it back.
 */
class SeekTaps {
    private var lastAt = Long.MIN_VALUE / 2
    private var lastRight = false
    private var moved = 0

    /** A tap on the [right] or left half at [at] milliseconds. */
    fun tap(right: Boolean, at: Long): Tap {
        val soon = right == lastRight && at - lastAt <= if (moved > 0) MORE_MS else DOUBLE_MS
        lastAt = at
        lastRight = right
        if (!soon) {
            moved = 0
            return Tap.Toggle
        }
        val first = moved == 0
        moved += STEP_SECONDS
        return Tap.Seek(forward = right, seconds = moved, undoToggle = first)
    }
}

/**
 * Makes two quick taps on a half of the picture seek, and tells [onSeek] so the screen can show it. A broadcast on
 * air has nowhere to seek to, and a player without its buttons (the small window, the bar) is left alone.
 */
@SuppressLint("ClickableViewAccessibility")
fun PlayerView.seekOnDoubleTap(onSeek: (Tap.Seek) -> Unit) {
    val taps = SeekTaps()
    var shownBefore = false
    val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val player = player
            val seekable = player != null && player.isCurrentMediaItemSeekable && !player.isCurrentMediaItemLive
            when (val tap = if (seekable) taps.tap(right = e.x >= width / 2f, at = e.eventTime) else Tap.Toggle) {
                Tap.Toggle -> {
                    shownBefore = isControllerFullyVisible
                    performClick()
                }
                is Tap.Seek -> {
                    // The buttons are still fading from the first tap, so another click would not put them back.
                    if (tap.undoToggle) if (shownBefore) showController() else hideController()
                    val length = player!!.duration.takeIf { it != C.TIME_UNSET }
                    val to = player.currentPosition + if (tap.forward) STEP_SECONDS * 1000L else -STEP_SECONDS * 1000L
                    player.seekTo(to.coerceIn(0, length ?: Long.MAX_VALUE))
                    onSeek(tap)
                }
            }
            return true
        }
    })
    // Every tap comes as a single one; SeekTaps does the pairing, so the first tap is not held back.
    detector.setOnDoubleTapListener(null)
    setOnTouchListener { _, event -> useController && detector.onTouchEvent(event) }
}

/** Says over the picture how far the taps have moved, on the side they were made, and goes away shortly after the last. */
@Composable
fun BoxScope.SeekFlash(seek: Tap.Seek?, onDone: () -> Unit) {
    if (seek == null) return
    LaunchedEffect(seek) {
        delay(700)
        onDone()
    }
    Text(
        if (seek.forward) "${seek.seconds}초 ▶▶" else "◀◀ ${seek.seconds}초",
        color = Color.White,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.align(if (seek.forward) Alignment.CenterEnd else Alignment.CenterStart)
            .padding(horizontal = 40.dp)
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
