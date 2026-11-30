package dev.openstream.platform.chzzk

import dev.openstream.platform.Channel
import dev.openstream.platform.PlatformId
import dev.openstream.platform.Playlist
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ChzzkPlaylistTest {
    private val channel = Channel(PlatformId.CHZZK, "0dad8baf12a436f722faa8e5001c5011", "따효니", "https://avatar")

    // Cut from CHZZK's own answers for this channel.
    private val list = """{"page":0,"size":1,"totalCount":32,"totalPages":2,"data":[{"playlistSeq":943,"name":"2026 치지직컵","videoCount":25,""" +
        """"thumbnailImageUrl":"https://video-phinf.pstatic.net/a.jpg","firstVideoNo":16268182,"readCount":61753,"updatedDate":"2026-11-30 15:40:42"}]}"""
    private val detail = """{"playlistSeq":943,"name":"2026 치지직컵","videoCount":25,"videos":[{"videoNo":16268182,"videoId":"67C7","videoType":"REPLAY",""" +
        """"videoTitle":"[2026 치지직컵] 팀 드래프트","thumbnailImageUrl":"https://video-phinf.pstatic.net/b.jpg","duration":35728,"readCount":7453,""" +
        """"publishDate":"2026-11-20 03:00:43","watchTimeline":null}]}"""

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test fun readsChannelPlaylists() {
        val page = chzzkPlaylists(json(list), channel, 0)
        assertEquals(
            Playlist(PlatformId.CHZZK, "playlist:943", "2026 치지직컵", channel, "https://video-phinf.pstatic.net/a.jpg", 25),
            page.items.single(),
        )
        assertEquals("1", page.next)
        assertEquals(null, chzzkPlaylists(json(list), channel, 1).next)
    }

    @Test fun readsPlaylistVideosInSeoulTime() {
        val item = chzzkPlaylistItems(json(detail), channel).single()
        assertEquals("video:16268182", item.id)
        assertEquals("[2026 치지직컵] 팀 드래프트", item.title)
        assertEquals(35728L, item.durationSeconds)
        assertEquals(channel, item.channel)
        assertEquals(ZonedDateTime.of(2026, 11, 20, 3, 0, 43, 0, ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli(), item.publishedAt)
    }

    @Test fun refreshesFromDetail() {
        val old = Playlist(PlatformId.CHZZK, "playlist:943", "옛 이름", channel, null, 3)
        assertEquals(
            old.copy(title = "2026 치지직컵", videoCount = 25, thumbnailUrl = "https://video-phinf.pstatic.net/b.jpg"),
            chzzkPlaylistOf(json(detail), old),
        )
    }
}
