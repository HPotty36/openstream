package dev.openstream.watch

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.openstream.platform.StreamItem
import dev.openstream.translate.autoTranslated
import dev.openstream.ui.PagedFooter
import dev.openstream.ui.VideoRow

/** What comes up when a video of a playlist ends: the next one, with the seconds left before it plays by itself, or the end. */
sealed interface UpNext {
    /** [secondsLeft]: null when it waits for a tap. */
    data class Next(val item: StreamItem, val secondsLeft: Int?) : UpNext
    data object End : UpNext
}

/**
 * Under the player while a playlist plays: its name and place, the previous and next videos, and the
 * switch that lets it go on by itself. Tapping the name opens the whole list to jump to another video.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistBar(queue: PlaylistQueue, autoplay: Boolean, onAutoplay: (Boolean) -> Unit, onPick: (Int) -> Unit) {
    var listOpen by remember { mutableStateOf(false) }
    val index = queue.index
    val count = maxOf(queue.playlist.videoCount ?: 0, queue.items.items.size)
    // A next video exists while the known list goes further, or more of it is still to load.
    val hasNext = index + 1 < queue.items.items.size || !queue.items.ended
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).clickable { listOpen = true }.padding(vertical = 8.dp)) {
            Text(
                autoTranslated(queue.playlist.title),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text("${index + 1}/$count", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = { onPick(index - 1) }, enabled = index > 0) { Icon(Icons.Outlined.SkipPrevious, contentDescription = "이전 영상") }
        IconButton(onClick = { onPick(index + 1) }, enabled = hasNext) { Icon(Icons.Outlined.SkipNext, contentDescription = "다음 영상") }
        Text("자동 재생", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, end = 6.dp))
        Switch(checked = autoplay, onCheckedChange = onAutoplay, modifier = Modifier.padding(end = 8.dp))
    }
    if (listOpen) {
        ModalBottomSheet(onDismissRequest = { listOpen = false }) {
            Text(
                autoTranslated(queue.playlist.title),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            // Opens at the video on now, not at the top of a long list.
            val state = rememberLazyListState(initialFirstVisibleItemIndex = (index - 1).coerceAtLeast(0))
            LazyColumn(state = state) {
                itemsIndexed(queue.items.items) { i, item ->
                    VideoRow(
                        item,
                        onClick = { listOpen = false; onPick(i) },
                        showChannel = item.channel.id != queue.playlist.channel.id,
                        note = if (i == index) "재생 중" else null,
                    )
                }
                item { PagedFooter(queue.items, empty = "영상이 없습니다.") }
            }
        }
    }
}

/** Over the player when a video of a playlist has ended or could not play. */
@Composable
fun UpNextCard(upNext: UpNext, error: String?, onPlayNow: () -> Unit, onCancel: () -> Unit, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (error != null) {
            Text(error, color = Color.White, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            TextButton(onClick = onRetry) { Text("다시 시도") }
        }
        when (upNext) {
            is UpNext.Next -> {
                Text("다음 영상", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                Text(
                    autoTranslated(upNext.item.title),
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
                val left = upNext.secondsLeft
                if (left != null) {
                    Text("${left}초 후 재생", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onCancel,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        ) { Text("취소") }
                        Button(onClick = onPlayNow) { Text("지금 재생") }
                    }
                } else {
                    Button(onClick = onPlayNow, modifier = Modifier.padding(top = 12.dp)) { Text("다음 영상 재생") }
                }
            }
            UpNext.End -> Text("재생목록을 다 봤습니다.", color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
