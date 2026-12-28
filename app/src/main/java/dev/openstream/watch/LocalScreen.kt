@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.openstream.watch

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import dev.openstream.captions.statusLabel
import dev.openstream.settings.LeaveMode
import dev.openstream.subtitles.SubtitleJob
import java.io.File
import kotlinx.coroutines.flow.Flow

/** The file, with the Korean subtitles made for it as a track of their own when there are any. */
private fun localItem(uri: Uri, subtitle: File?): MediaItem {
    val item = MediaItem.Builder().setUri(uri)
    if (subtitle != null) {
        item.setSubtitleConfigurations(
            listOf(
                MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subtitle))
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLanguage("ko")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build(),
            ),
        )
    }
    return item.build()
}

/**
 * Plays a file saved on the phone. Nothing but the video: there are no comments to show for a file.
 * [subtitle] is the finished SRT; without one, a button makes subtitles or says how far they are.
 * [onSaveToFolder] is for finished subtitles of a video outside the app's own folder.
 */
@Composable
fun LocalScreen(
    uri: Uri,
    title: String,
    job: SubtitleJob?,
    subtitle: File?,
    onMakeSubtitles: () -> Unit,
    onRemakeSubtitles: () -> Unit,
    onSaveToFolder: (() -> Unit)?,
    active: Boolean,
    pip: Boolean,
    leaveMode: LeaveMode,
    keys: Flow<Int>,
    onPlaying: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var askRemake by remember { mutableStateOf(false) }
    if (askRemake) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { askRemake = false },
            title = { Text("자막 다시 만들기") },
            text = { Text("소리를 처음부터 다시 받아쓰고 번역합니다. 번역에는 API 사용료가 다시 듭니다.") },
            confirmButton = { TextButton(onClick = { askRemake = false; onRemakeSubtitles() }) { Text("다시 만들기") } },
            dismissButton = { TextButton(onClick = { askRemake = false }) { Text("취소") } },
        )
    }
    val player = remember {
        buildPlayer(context).apply {
            setMediaItem(localItem(uri, subtitle))
            prepare()
        }
    }
    // Subtitles added or removed while the video is open update the player at once, where the video is.
    var hasSubtitle by remember { mutableStateOf(subtitle != null) }
    LaunchedEffect(subtitle != null) {
        val nowHas = subtitle != null
        if (nowHas != hasSubtitle) {
            failed = false
            player.setMediaItem(localItem(uri, subtitle), player.currentPosition)
            player.prepare()
            hasSubtitle = nowHas
        }
    }
    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) { failed = true }
        }
        player.addListener(listener)
        onDispose {
            player.release()
            context.findActivity()?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    PlayerHousekeeping(player, title, active, leaveMode, keys, onPlaying) {}

    var seekFlash by remember { mutableStateOf<Tap.Seek?>(null) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val landscapeNow by rememberUpdatedState(landscape)
    val screenHold = rememberScreenHold()
    HideSystemBars(landscape && active && !pip)
    BackHandler(active && screenHold.hold == Hold.LANDSCAPE) { screenHold.hold = Hold.PORTRAIT }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    this.player = player
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setShowSubtitleButton(true)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility -> controls = visibility == View.VISIBLE })
                    subtitleView?.apply {
                        setApplyEmbeddedStyles(false)
                        setStyle(
                            CaptionStyleCompat(
                                android.graphics.Color.WHITE, 0x99000000.toInt(), android.graphics.Color.TRANSPARENT,
                                CaptionStyleCompat.EDGE_TYPE_NONE, android.graphics.Color.WHITE, null,
                            ),
                        )
                        setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.25f)
                    }
                    setFullscreenButtonClickListener { full -> pressedHold(full, landscapeNow)?.let { hold -> screenHold.hold = hold } }
                    seekOnDoubleTap { seekFlash = it }
                }
            },
            update = {
                it.setFullscreenButtonState(landscape)
                it.useController = !pip
            },
            onRelease = { it.player = null },
            // Upright, the buttons stay clear of the status bar and the gesture bar; turned, the picture takes the whole screen.
            modifier = if (landscape || pip) Modifier.fillMaxSize() else Modifier.fillMaxSize().systemBarsPadding(),
        )
        if (!pip) SeekFlash(seekFlash) { seekFlash = null }
        // Shown with the player's own buttons, so they are not over the picture the whole time.
        if (!pip && controls) {
            Row(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp)) {
                val colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
                if (subtitle == null) TextButton(onClick = onMakeSubtitles, colors = colors) { Text(statusLabel(job)) }
                if (subtitle != null) TextButton(onClick = { askRemake = true }, colors = colors) { Text("자막 다시 만들기") }
                if (subtitle != null && onSaveToFolder != null) TextButton(onClick = onSaveToFolder, colors = colors) { Text("영상 폴더에도 저장") }
            }
        }
        if (failed) {
            Text(
                "이 파일을 재생하지 못했습니다.",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        }
    }
}
