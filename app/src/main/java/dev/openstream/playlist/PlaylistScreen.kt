package dev.openstream.playlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.openstream.library.Library
import dev.openstream.library.PlaylistProgress
import dev.openstream.library.playLabel
import dev.openstream.library.resumeIndex
import dev.openstream.platform.Channel
import dev.openstream.platform.Playlist
import dev.openstream.platform.StreamingPlatform
import dev.openstream.share.share
import dev.openstream.share.shareLink
import dev.openstream.translate.TextKind
import dev.openstream.translate.autoTranslated
import dev.openstream.ui.Paged
import dev.openstream.ui.PagedFooter
import dev.openstream.ui.VideoRow
import dev.openstream.watch.PlaylistQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Past this many videos the place to go on from is not looked for any further. */
private const val RESUME_SEARCH = 2000

/**
 * One playlist: its videos, a button that plays it from the start or goes on where it was left,
 * and saving it to the library. Playing hands [onPlay] the list as loaded so far.
 */
@Composable
fun PlaylistScreen(
    platform: StreamingPlatform,
    playlist: Playlist,
    library: Library,
    onBack: () -> Unit,
    onChannel: (Channel) -> Unit,
    onPlay: (PlaylistQueue) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf(playlist) }
    // A saved playlist may have been renamed or grown since; the page and the library both take the news.
    LaunchedEffect(playlist.id) {
        try {
            val fresh = platform.playlist(playlist)
            shown = fresh
            library.updatePlaylist(fresh)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The list below reports a playlist that cannot be read.
        }
    }
    val videos = remember(playlist.id) { Paged(scope) { platform.playlistItems(playlist, it) } }
    val changes by library.changes.collectAsState()
    val progress by produceState<PlaylistProgress?>(null, changes) { value = library.playlistProgress(playlist) }
    val saved by produceState<Boolean?>(null, changes) { value = library.isPlaylistSaved(playlist) }
    val positions by produceState(emptyMap<String, Long>(), changes, videos.items.size) { value = library.positions(videos.items) }
    var starting by remember { mutableStateOf(false) }

    val playAt: (Int) -> Unit = { index -> onPlay(PlaylistQueue(shown, videos, index)) }
    // Goes on with the recorded video, wherever it now is; the pages up to it load first.
    val playOn: () -> Unit = {
        if (!starting) {
            starting = true
            scope.launch {
                try {
                    val recorded = progress?.takeIf { !it.finished }
                    if (recorded != null) {
                        videos.loadUntil { list -> list.any { it.id == recorded.itemId } || list.size >= RESUME_SEARCH }
                    } else {
                        videos.loadUntil { it.isNotEmpty() }
                    }
                    val list = videos.items
                    if (list.isNotEmpty()) playAt(resumeIndex(list.map { it.id }, progress))
                } finally {
                    starting = false
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "뒤로") }
            Text(
                autoTranslated(shown.title),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            val context = LocalContext.current
            shareLink(shown)?.let { link ->
                IconButton(onClick = { context.share(link, shown.title) }) { Icon(Icons.Outlined.Share, contentDescription = "공유") }
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    val details = listOfNotNull(
                        autoTranslated(shown.channel.name, TextKind.NAME).takeIf { it.isNotBlank() },
                        shown.videoCount?.let { "영상 ${it}개" },
                    ).joinToString(" · ")
                    Text(
                        details,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = shown.channel.id.isNotEmpty()) { onChannel(shown.channel) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = playOn, enabled = !starting, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(playLabel(progress))
                        }
                        when (saved) {
                            null -> {}
                            else -> OutlinedButton(
                                onClick = { scope.launch { library.savePlaylist(shown, saved != true) } },
                                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                            ) {
                                Icon(if (saved == true) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (saved == true) "저장됨" else "저장")
                            }
                        }
                    }
                }
            }
            itemsIndexed(videos.items) { index, item ->
                val next = progress?.takeIf { !it.finished && it.itemId == item.id } != null
                VideoRow(
                    item,
                    onClick = { playAt(index) },
                    // A YouTube playlist can hold other channels' videos; only those need the name.
                    showChannel = item.channel.id != shown.channel.id,
                    watched = positions[item.id]?.let { at -> item.durationSeconds?.takeIf { it > 0 }?.let { at / (it * 1000f) } },
                    note = if (next) "이어볼 차례" else null,
                )
            }
            item { PagedFooter(videos, empty = "영상이 없습니다.") }
        }
    }
}
