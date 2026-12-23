package dev.openstream.channel

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import dev.openstream.ui.VideoCard
import dev.openstream.ui.windowLayout
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.outlined.Share
import dev.openstream.share.share
import dev.openstream.share.shareLink
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import dev.openstream.library.Library
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.openstream.platform.Channel
import dev.openstream.platform.ChannelTab
import dev.openstream.platform.Playlist
import dev.openstream.playlist.PlaylistCard
import dev.openstream.playlist.PlaylistRow
import dev.openstream.platform.StreamItem
import dev.openstream.platform.StreamingPlatform
import dev.openstream.translate.TextKind
import dev.openstream.translate.TranslatableText
import dev.openstream.translate.autoTranslated
import dev.openstream.ui.Paged
import dev.openstream.ui.PagedFooter
import dev.openstream.ui.VideoRow

private val ALL_TABS = listOf(
    ChannelTab.VIDEOS to "동영상",
    ChannelTab.SHORTS to "쇼츠",
    ChannelTab.LIVE to "라이브",
)

@Composable
fun ChannelScreen(
    platform: StreamingPlatform,
    channel: Channel,
    library: Library,
    appScope: CoroutineScope,
    onSubscribed: (Channel) -> Unit,
    onBack: () -> Unit,
    onItem: (StreamItem) -> Unit,
    /** Opens a web address from the channel's about text. */
    onLink: (String) -> Unit,
    onPlaylist: (Playlist) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val TABS = remember(platform) { ALL_TABS.filter { it.first in platform.channelTabs } }
    val lists = remember(channel.id, TABS) {
        TABS.associate { (tab, _) -> tab to Paged(scope) { platform.channelItems(channel.id, tab, it) } }
    }
    val playlists = remember(channel.id) { Paged(scope) { platform.channelPlaylists(channel.id, it) } }
    var selected by remember(channel.id, TABS) { mutableStateOf(TABS.firstOrNull()?.first ?: ChannelTab.VIDEOS) }
    // The playlists tab comes last, where the platform has playlists; it is not one of the video lists.
    var showPlaylists by remember(channel.id) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "뒤로") }
            dev.openstream.ui.ChannelAvatar(channel, 36.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                autoTranslated(channel.name, TextKind.NAME),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            val context = LocalContext.current
            shareLink(channel)?.let { link ->
                IconButton(onClick = { context.share(link, channel.name) }) { Icon(Icons.Outlined.Share, contentDescription = "공유") }
            }
            val changes by library.changes.collectAsState()
            val subscribed by produceState<Boolean?>(null, changes, channel.id) { value = library.isSubscribed(channel) }
            when (subscribed) {
                true -> OutlinedButton(onClick = { appScope.launch { library.unsubscribe(channel) } }) { Text("구독 중") }
                false -> Button(onClick = { appScope.launch { library.subscribe(listOf(channel)); onSubscribed(channel) } }) { Text("구독") }
                null -> {}
            }
        }
        val about by produceState<String?>(null, channel.id) { value = runCatching { platform.about(channel.id) }.getOrNull() }
        about?.trim()?.takeIf { it.isNotEmpty() }?.let {
            // A long about scrolls in its own box, so opening it never pushes the videos off screen.
            TranslatableText(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                collapsedLines = 2,
                onLink = onLink,
                modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            )
        }
        val selectedIndex = if (showPlaylists) TABS.size else TABS.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        if (TABS.isNotEmpty() || platform.hasPlaylists) PrimaryTabRow(selectedTabIndex = selectedIndex) {
            TABS.forEach { (tab, label) ->
                Tab(
                    selected = !showPlaylists && selected == tab,
                    onClick = { selected = tab; showPlaylists = false },
                    text = { Text(label) },
                    // Only the open tab carries the accent; the others stay quiet.
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (platform.hasPlaylists) {
                Tab(
                    selected = showPlaylists,
                    onClick = { showPlaylists = true },
                    text = { Text("재생목록") },
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (showPlaylists) {
            if (windowLayout().tablet) {
                LazyVerticalGrid(GridCells.Adaptive(260.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
                    gridItemsIndexed(playlists.items, key = { i, playlist -> "${playlist.id}#$i" }) { _, playlist ->
                        PlaylistCard(playlist, onClick = { onPlaylist(playlist) })
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) { PagedFooter(playlists, empty = "재생목록이 없습니다.") }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(playlists.items, key = { i, playlist -> "${playlist.id}#$i" }) { _, playlist ->
                        PlaylistRow(playlist, note = null, onClick = { onPlaylist(playlist) })
                    }
                    item { PagedFooter(playlists, empty = "재생목록이 없습니다.") }
                }
            }
        } else {
            val list = lists[selected] ?: lists.values.firstOrNull() ?: return@Column
            if (windowLayout().tablet) {
                LazyVerticalGrid(GridCells.Adaptive(260.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
                    gridItemsIndexed(list.items, key = { i, item -> "${item.id}#$i" }) { _, item ->
                        VideoCard(item, onClick = { onItem(item) }, showChannel = false)
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) { PagedFooter(list, empty = "올라온 영상이 없습니다.") }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(list.items, key = { i, item -> "${item.id}#$i" }) { _, item ->
                        VideoRow(item, onClick = { onItem(item) }, showChannel = false)
                    }
                    item { PagedFooter(list, empty = "올라온 영상이 없습니다.") }
                }
            }
        }
    }
}
