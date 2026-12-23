package dev.openstream.watch

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.provider.Settings
import android.view.OrientationEventListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Which way the full-screen button holds the screen, until the phone itself is turned that way. */
enum class Hold { LANDSCAPE, PORTRAIT }

/**
 * What a call of the player's full-screen listener asks for. Media3 calls it for a press, and also when the app
 * sets the button to match the screen, as it does after the phone turns by itself; that is no press, so null.
 */
fun pressedHold(full: Boolean, showingFullscreen: Boolean): Hold? = when {
    full == showingFullscreen -> null
    full -> Hold.LANDSCAPE
    else -> Hold.PORTRAIT
}

/**
 * Once the phone is turned the way it is held, the screen is the phone's again, so turning it back later turns
 * the screen too. With rotation locked a hold stays: letting go of landscape would drop straight to portrait.
 */
fun holdAfterTurn(hold: Hold?, sideways: Boolean, autoRotate: Boolean): Hold? = when {
    hold == null || !autoRotate -> hold
    (hold == Hold.LANDSCAPE) == sideways -> null
    else -> hold
}

/** How the phone is turned, from the sensor's angle: true sideways, false upright, null halfway or lying flat. */
fun phoneTurn(angle: Int): Boolean? = when {
    angle < 0 -> null
    angle in 60..120 || angle in 240..300 -> true
    angle <= 30 || angle >= 330 || angle in 150..210 -> false
    else -> null
}

fun orientationOf(hold: Hold?): Int = when (hold) {
    Hold.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    Hold.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    null -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}

/** A player's hold on the screen direction; [hold] null leaves it to the phone. */
class ScreenHold {
    var hold by mutableStateOf<Hold?>(null)
}

/** Applies the hold to the activity and lets go of it once the phone is turned the way it holds. */
@Composable
fun rememberScreenHold(): ScreenHold {
    val context = LocalContext.current
    val state = remember { ScreenHold() }
    val hold = state.hold
    LaunchedEffect(hold) { context.findActivity()?.requestedOrientation = orientationOf(hold) }
    DisposableEffect(hold) {
        if (hold == null) return@DisposableEffect onDispose {}
        val sensor = object : OrientationEventListener(context) {
            override fun onOrientationChanged(angle: Int) {
                val current = state.hold ?: return
                val sideways = phoneTurn(angle) ?: return
                if ((current == Hold.LANDSCAPE) != sideways) return
                state.hold = holdAfterTurn(current, sideways, autoRotate(context))
            }
        }
        if (sensor.canDetectOrientation()) sensor.enable()
        onDispose { sensor.disable() }
    }
    return state
}

private fun autoRotate(context: Context): Boolean =
    Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
