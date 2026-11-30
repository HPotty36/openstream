package dev.openstream.watch

import dev.openstream.platform.Channel
import dev.openstream.platform.ItemKind
import dev.openstream.platform.Page
import dev.openstream.platform.PlatformId
import dev.openstream.platform.Playlist
import dev.openstream.platform.StreamItem
import dev.openstream.ui.Paged
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistQueueTest {
    private val channel = Channel(PlatformId.YOUTUBE, "c", "c")
    private val playlist = Playlist(PlatformId.YOUTUBE, "p", "p", channel)

    /** Three pages: v0..v9, v10..v19, v20..v24. */
    private fun videos(token: String?): Page<StreamItem> {
        val from = token?.toInt() ?: 0
        val to = minOf(from + 10, 25)
        val items = (from until to).map { StreamItem(PlatformId.YOUTUBE, "v$it", ItemKind.VIDEO, "v$it", channel) }
        return Page(items, if (to < 25) "$to" else null)
    }

    @Test fun loadsAsFarAsTheVideoAsked() = runBlocking {
        val queue = PlaylistQueue(playlist, Paged(this) { videos(it) }, start = 0)
        assertEquals("v15", queue.itemAt(15)?.id)
        assertEquals(20, queue.items.items.size)
        assertNull(queue.itemAt(-1))
        assertNull(queue.itemAt(25))
        assertEquals(25, queue.items.items.size)
    }
}
