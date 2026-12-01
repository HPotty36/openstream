package dev.openstream.platform.vk

import dev.openstream.platform.Channel
import dev.openstream.platform.ItemKind
import dev.openstream.platform.PlatformException
import dev.openstream.platform.PlatformId
import dev.openstream.platform.Playlist
import dev.openstream.platform.SourceType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

// Cut down from VK's own answers, December 2026.
class VkJsonTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val evgen = Channel(PlatformId.VK, "-90199118", "ЕвгенБро", "https://sun9/g200.jpg")
    private val owners = mapOf(-90199118L to evgen)
    private val images = """[{"url":"https://sun9/a130.jpg","width":130,"height":96},{"url":"https://sun9/a800.jpg","width":800,"height":450},""" +
        """{"url":"https://sun9/a1280.jpg","width":1280,"height":720}]"""

    private fun video(id: Long = 456243712, owner: Long = -90199118, extra: String = "") =
        """{"owner_id":$owner,"id":$id,"title":"Майнкрафт но НУБ и ПРО","duration":1102,"date":1795345200,""" +
            """"description":"В этом Видео","image":$images$extra}"""

    private val files = ""","files":{"mp4_360":"https://vkvd/360","mp4_1080":"https://vkvd/1080","mp4_720":"https://vkvd/720",""" +
        """"hls":"https://vkvd/video.m3u8","dash_sep":"https://vkvd/dash","failover_host":"vkvd631.okcdn.ru"}"""

    @Test fun ownersAreCommunitiesAndPeople() {
        val found = vkOwners(json(
            """{"groups":[{"id":90199118,"name":"ЕвгенБро","screen_name":"eugenbro","photo_200":"https://sun9/g200.jpg"}],""" +
                """"profiles":[{"id":1,"first_name":"Павел","last_name":"Дуров","photo_200":"https://sun9/p200.jpg"}]}""",
        ))
        assertEquals(evgen, found[-90199118L])
        assertEquals(Channel(PlatformId.VK, "1", "Павел Дуров", "https://sun9/p200.jpg"), found[1L])
    }

    @Test fun readsAVideo() {
        val item = vkItem(json(video()), owners)!!
        assertEquals("-90199118_456243712", item.id)
        assertEquals(PlatformId.VK, item.platform)
        assertEquals(ItemKind.VIDEO, item.kind)
        assertEquals("Майнкрафт но НУБ и ПРО", item.title)
        assertEquals(evgen, item.channel)
        assertEquals(1102L, item.durationSeconds)
        assertEquals(1_795_345_200_000L, item.publishedAt)
        assertEquals("https://sun9/a800.jpg", item.thumbnailUrl)
        assertNull(item.blocked)
        assertEquals(false, item.ageRestricted)
    }

    @Test fun aVideoWithAnUnknownOwnerStillLists() {
        val item = vkItem(json(video(owner = -5)), owners)!!
        assertEquals(Channel(PlatformId.VK, "-5", ""), item.channel)
        assertNull(vkItem(json("""{"title":"no ids"}"""), owners))
    }

    @Test fun aStartedBroadcastIsLive() {
        assertEquals(ItemKind.LIVE, vkItem(json(video(extra = ""","live_status":"started"""")), owners)!!.kind)
        assertEquals(ItemKind.VIDEO, vkItem(json(video(extra = ""","live_status":"postlive"""")), owners)!!.kind)
    }

    @Test fun regionLockIsLabelled() {
        fun blocked(title: String) = vkItem(json(video(extra = ""","restriction":{"title":"$title","can_play":0}""")), owners)!!.blocked
        assertEquals(REGION_BLOCKED, blocked("Недоступно в вашем регионе"))
        assertEquals(REGION_BLOCKED, blocked("This video is not available in your country"))
        assertEquals(REGION_BLOCKED, blocked("Not available in your region"))
        assertEquals("Video is private", blocked("Video is private"))
    }

    @Test fun listsPageByOffset() {
        fun page(count: Int, size: Int) = """{"count":$count,"items":[${(1..size).joinToString(",") { video(id = it.toLong()) }}],"groups":[]}"""
        val middle = vkList(json(page(65, 30)), 30)
        assertEquals(30, middle.items.size)
        assertEquals("60", middle.next)
        assertNull(vkList(json(page(65, 5)), 60).next)
        assertNull(vkList(json(page(65, 0)), 0).next)
        // The owners come with the list itself.
        val withOwner = """{"count":1,"items":[${video()}],"groups":[{"id":90199118,"name":"ЕвгенБро","photo_200":"https://sun9/g200.jpg"}]}"""
        assertEquals(evgen, vkList(json(withOwner), 0).items.single().channel)
    }

    @Test fun catalogKeepsItsOrderAndNextPage() {
        val blocks = """[{"data_type":"search_filter"},{"data_type":"none"},{"data_type":"catalog_videos","videos_ids":["-1_2","-1_1","-1_9"]}]"""
        val rest = """"catalog_videos":[{"video":${video(id = 1, owner = -1)}},{"video":${video(id = 2, owner = -1)}}],"groups":[{"id":1,"name":"One"}]"""
        val first = vkCatalog(json("""{"catalog":{"sections":[{"id":"SEC","blocks":$blocks,"next_from":"FROM 2"}]},$rest}"""))
        assertEquals(listOf("-1_2", "-1_1"), first.items.map { it.id })
        assertEquals("One", first.items.first().channel.name)
        assertEquals("SEC|FROM 2", first.next)
        val later = vkCatalog(json("""{"section":{"id":"SEC","blocks":$blocks},$rest}"""))
        assertEquals(listOf("-1_2", "-1_1"), later.items.map { it.id })
        assertNull(later.next)
    }

    @Test fun authorsComeInTheirOrder() {
        val answer = """{"catalog":{"sections":[{"id":"S","blocks":[{"data_type":"search_filter"},""" +
            """{"data_type":"search_authors","search_author_items":[{"id":-2},{"id":-1},{"id":-3}]}]}]},""" +
            """"groups":[{"id":1,"name":"One","photo_200":"https://one"},{"id":2,"name":"Two"}]}"""
        assertEquals(
            listOf(Channel(PlatformId.VK, "-2", "Two"), Channel(PlatformId.VK, "-1", "One", "https://one")),
            vkAuthors(json(answer)),
        )
    }

    @Test fun commentsUnwrapMentions() {
        val answer = """{"count":40,"current_level_count":40,"items":[""" +
            """{"id":100012060,"from_id":5,"date":1796029162,"text":"[id5|Ира], спасибо","likes":{"count":3}},""" +
            """{"id":100012061,"from_id":-7,"date":1796029100,"text":"[club7|Клуб] ok","likes":{"count":0}},""" +
            """{"id":100012062,"from_id":5,"date":1796029000,"text":"","attachments":[{"type":"sticker"}]}],""" +
            """"profiles":[{"id":5,"first_name":"Ира","last_name":"К","photo_100":"https://p100"}],"groups":[{"id":7,"name":"Клуб","photo_100":"https://g100"}]}"""
        val page = vkComments(json(answer), 0)
        // A sticker alone has no words to show.
        assertEquals(2, page.items.size)
        val first = page.items[0]
        assertEquals("100012060", first.id)
        assertEquals("Ира К", first.author)
        assertEquals("https://p100", first.authorAvatarUrl)
        assertEquals("Ира, спасибо", first.text)
        assertEquals(1_796_029_162_000L, first.publishedAt)
        assertEquals(3, first.likeCount)
        assertEquals("Клуб", page.items[1].author)
        assertEquals("Клуб ok", page.items[1].text)
        assertEquals("3", page.next)
    }

    @Test fun playlistsOfAChannel() {
        val channel = Channel(PlatformId.VK, "-31547740", "Кино")
        val answer = """{"count":7,"items":[{"id":51573776,"owner_id":-31547740,"title":"Джентльмены - 2 сезон","count":9,"image":$images}]}"""
        val page = vkPlaylists(json(answer), channel, 0)
        assertEquals(
            Playlist(PlatformId.VK, "-31547740_51573776", "Джентльмены - 2 сезон", channel, "https://sun9/a800.jpg", 9),
            page.items.single(),
        )
        assertEquals("1", page.next)
        val old = page.items.single().copy(title = "old", videoCount = 1, thumbnailUrl = null)
        assertEquals(page.items.single(), vkPlaylistOf(json(answer).let { (it["items"] as kotlinx.serialization.json.JsonArray)[0].jsonObject }, old))
    }

    @Test fun playsHlsWithTheVkAgent() {
        val playback = vkPlayback(json(video(extra = files)), owners)
        assertEquals("В этом Видео", playback.description)
        val source = playback.sources.single()
        assertEquals("https://vkvd/video.m3u8", source.url)
        assertEquals(SourceType.HLS, source.type)
        assertEquals(VK_AGENT, source.userAgent)
        assertEquals("-90199118_456243712", playback.item.id)
    }

    @Test fun playsMp4WhenThereIsNoHls() {
        val sources = vkPlayback(json(video(extra = ""","files":{"mp4_360":"https://vkvd/360","mp4_720":"https://vkvd/720"}""")), owners).sources
        assertEquals(listOf("https://vkvd/720", "https://vkvd/360"), sources.map { it.url })
        assertEquals(listOf(720, 360), sources.map { it.height })
        assertEquals(setOf(SourceType.PROGRESSIVE), sources.map { it.type }.toSet())
        assertEquals(setOf(VK_AGENT), sources.map { it.userAgent }.toSet())
    }

    @Test fun regionLockSaysSo() {
        val locked = json(video(extra = ""","restriction":{"title":"Недоступно в вашем регионе","can_play":0}"""))
        val thrown = assertThrows(PlatformException::class.java) { vkPlayback(locked, owners) }
        assertEquals("한국에서는 볼 수 없는 영상입니다.", thrown.message)
    }

    @Test fun noFilesSaysSo() {
        val thrown = assertThrows(PlatformException::class.java) { vkPlayback(json(video()), owners) }
        assertEquals("재생 주소를 찾지 못했습니다.", thrown.message)
    }

    @Test fun downloadsAreWholeMp4sBestFirst() {
        val options = vkDownloads(json(video(extra = files)))
        assertEquals(listOf("1080p", "720p", "360p"), options.map { it.label })
        assertEquals(listOf("https://vkvd/1080", "https://vkvd/720", "https://vkvd/360"), options.map { it.fileUrl })
        assertEquals(setOf(VK_AGENT), options.map { it.userAgent }.toSet())
        assertEquals(emptyList<Any>(), vkDownloads(json(video(extra = files + ""","live_status":"started""""))))
    }
}
