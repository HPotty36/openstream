package dev.openstream.platform.youtube

import dev.openstream.platform.Channel
import dev.openstream.platform.ItemKind
import dev.openstream.platform.PlatformId
import dev.openstream.platform.StreamItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeLiveTest {
    // The shapes below are what YouTube answered on 2026-12-28, cut down to what is read.
    @Test fun aChannelOnAirResolvesToItsBroadcast() {
        val json = """{"endpoint":{"clickTrackingParams":"x","commandMetadata":{"webCommandMetadata":{"url":"/watch?v=CGw1pWBe8RI"}},
            "watchEndpoint":{"videoId":"CGw1pWBe8RI"}}}"""
        assertEquals("CGw1pWBe8RI", parseLiveAddress(json))
    }

    @Test fun aChannelOffAirResolvesToNothing() {
        assertNull(parseLiveAddress("""{"endpoint":{"browseEndpoint":{"browseId":"UCuAXFkgsw1L7xaCfnd5JJOw"}}}"""))
        assertNull(parseLiveAddress("not json"))
    }

    @Test fun aBroadcastOnAirIsLive() {
        val json = """{"videoDetails":{"videoId":"a","title":"Mornings","isLive":true,"isLiveContent":true,
            "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/s.jpg","width":120},{"url":"https://i.ytimg.com/l.jpg","width":480}]}},
            "microformat":{"playerMicroformatRenderer":{"liveBroadcastDetails":{"isLiveNow":true,"startTimestamp":"2026-12-28T06:24:02+00:00"}}}}"""
        assertEquals(LiveAnswer(live = true, title = "Mornings", thumbnailUrl = "https://i.ytimg.com/l.jpg"), parseLiveAnswer(json))
    }

    @Test fun aBroadcastThatEndedOrIsToComeIsNotLive() {
        val ended = """{"videoDetails":{"title":"t","isLiveContent":true,"lengthSeconds":"28378"},"microformat":{"playerMicroformatRenderer":{
            "liveBroadcastDetails":{"isLiveNow":false,"startTimestamp":"2026-12-27T10:59:18+00:00","endTimestamp":"2026-12-27T18:52:13+00:00"}}}}"""
        val toCome = """{"videoDetails":{"title":"t","isLiveContent":true,"isUpcoming":true},"microformat":{"playerMicroformatRenderer":{
            "liveBroadcastDetails":{"isLiveNow":false,"startTimestamp":"2027-01-01T00:00:00+00:00"}}}}"""
        assertEquals(false, parseLiveAnswer(ended)?.live)
        assertEquals(false, parseLiveAnswer(toCome)?.live)
        assertEquals(false, parseLiveAnswer("""{"videoDetails":{"title":"t","isLiveContent":false}}""")?.live)
    }

    @Test fun anAnswerWithoutTheVideoSaysNothing() {
        assertNull(parseLiveAnswer("""{"playabilityStatus":{"status":"ERROR"}}"""))
        assertNull(parseLiveAnswer("not json"))
    }

    private val channel = Channel(PlatformId.YOUTUBE, "https://www.youtube.com/channel/UCx", "채널")
    private fun item(id: String, kind: ItemKind = ItemKind.VIDEO) =
        StreamItem(PlatformId.YOUTUBE, "https://www.youtube.com/watch?v=$id", kind, "제목 $id", channel, publishedAt = 5)

    @Test fun theBroadcastAmongTheNewestBecomesALiveItemWhereItIs() {
        val out = withLive(listOf(item("a"), item("live"), item("b")), channel, "live", LiveAnswer(true, "방송", "https://i.ytimg.com/l.jpg"))
        assertEquals(listOf(item("a"), item("live", ItemKind.LIVE), item("b")), out)
    }

    // A broadcast that runs for weeks is not among the channel's fifteen newest.
    @Test fun aBroadcastThatIsNotAmongTheNewestIsPutInFront() {
        val out = withLive(listOf(item("a")), channel, "long", LiveAnswer(true, "24시간", "https://i.ytimg.com/l.jpg"))
        assertEquals(
            listOf(
                StreamItem(PlatformId.YOUTUBE, "https://www.youtube.com/watch?v=long", ItemKind.LIVE, "24시간", channel, thumbnailUrl = "https://i.ytimg.com/l.jpg"),
                item("a"),
            ),
            out,
        )
    }

    @Test fun aChannelOnAirGetsItsLiveItem() = runBlocking {
        val asked = mutableListOf<String>()
        val out = liveItems(listOf(item("a")), channel, resolve = { "a" }, ask = { asked += it; LiveAnswer(true, "t", null) })
        assertEquals(listOf(ItemKind.LIVE), out.map { it.kind })
        assertEquals(listOf("a"), asked)
    }

    @Test fun aChannelOffAirIsNotAskedAbout() = runBlocking {
        val asked = mutableListOf<String>()
        val out = liveItems(listOf(item("a")), channel, resolve = { null }, ask = { asked += it; null })
        assertEquals(listOf(item("a")), out)
        assertEquals(emptyList<String>(), asked)
    }

    // A channel's /live address also leads to a broadcast that has not started yet.
    @Test fun aBroadcastToComeLeavesTheNewestAsTheyAre() = runBlocking {
        val items = listOf(item("soon"), item("a"))
        assertEquals(items, liveItems(items, channel, resolve = { "soon" }, ask = { LiveAnswer(false, "t", null) }))
        assertEquals(items, liveItems(items, channel, resolve = { "soon" }, ask = { null }))
    }
}
