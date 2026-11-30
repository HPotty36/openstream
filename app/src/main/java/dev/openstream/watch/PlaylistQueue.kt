package dev.openstream.watch

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.openstream.platform.Playlist
import dev.openstream.platform.StreamItem
import dev.openstream.ui.Paged

/**
 * Playing through a playlist: its videos as far as they are loaded, shared with the playlist's page,
 * and which one is on. The next page is fetched only when playback gets there.
 */
class PlaylistQueue(val playlist: Playlist, val items: Paged<StreamItem>, start: Int) {
    var index by mutableIntStateOf(start)

    val current: StreamItem get() = items.items[index]

    /** The video at [i], loading pages up to it; null before the first or past the last. */
    suspend fun itemAt(i: Int): StreamItem? {
        if (i < 0) return null
        items.loadUntil { it.size > i }
        return items.items.getOrNull(i)
    }
}
