package dev.openstream.feed

import dev.openstream.platform.Channel
import dev.openstream.platform.ItemKind
import dev.openstream.platform.PlatformId
import dev.openstream.platform.StreamItem
import org.junit.Assert.assertEquals
import org.junit.Test

class FreshItemsTest {
    private val channel = Channel(PlatformId.YOUTUBE, "c", "채널")
    private fun item(id: String, kind: ItemKind = ItemKind.VIDEO) = StreamItem(PlatformId.YOUTUBE, id, kind, id, channel)

    @Test fun whatTheFeedDidNotHaveIsNew() {
        val items = listOf(item("old"), item("new"))
        assertEquals(listOf(item("new")), freshItems(items, known = setOf("youtube|old"), wasLive = emptySet(), first = false))
    }

    @Test fun theFirstRefreshBringsNothingNew() {
        assertEquals(emptyList<StreamItem>(), freshItems(listOf(item("a")), known = emptySet(), wasLive = emptySet(), first = true))
    }

    // A YouTube broadcast is in the feed before it starts, as a video with the same address.
    @Test fun aKnownVideoThatWentOnAirIsNew() {
        val live = item("stream", ItemKind.LIVE)
        assertEquals(listOf(live), freshItems(listOf(live), known = setOf("youtube|stream"), wasLive = emptySet(), first = false))
    }

    @Test fun aBroadcastStillOnAirIsNotNewAgain() {
        val live = item("stream", ItemKind.LIVE)
        val keys = setOf("youtube|stream")
        assertEquals(emptyList<StreamItem>(), freshItems(listOf(live), known = keys, wasLive = keys, first = false))
    }
}
