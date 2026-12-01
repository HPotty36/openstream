package dev.openstream.platform.vk

import dev.openstream.platform.ChannelTab
import dev.openstream.platform.PlatformException
import dev.openstream.platform.SearchResult
import dev.openstream.platform.SourceType
import dev.openstream.platform.youtube.USER_AGENT
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Talks to the real VK, so it only runs with -Plive=true. */
class VkLiveCheck {
    private val client = OkHttpClient()

    @Before fun onlyWhenAsked() = assumeTrue(System.getProperty("live") == "true")

    private fun status(url: String, agent: String, range: Boolean = false): Int =
        client.newCall(Request.Builder().url(url).header("User-Agent", agent).apply { if (range) header("Range", "bytes=0-2047") }.build())
            .execute().use { it.code }

    @Test fun searchPlaybackAndDownloads() = runBlocking {
        val vk = VkPlatform(client)
        val results = vk.search("minecraft")
        val channels = results.items.filterIsInstance<SearchResult.OfChannel>().map { it.channel }
        val items = results.items.filterIsInstance<SearchResult.OfItem>().map { it.item }
        println("LIVE vk search: channels=${channels.map { "${it.name} ${it.id}" }} videos=${items.size} next=${results.next != null}")
        assertTrue(channels.isNotEmpty() && items.isNotEmpty())
        val second = vk.search("minecraft", results.next)
        println("LIVE vk search page 2: ${second.items.size} next=${second.next != null}")
        assertTrue(second.items.isNotEmpty())

        val video = items.first { it.blocked == null }
        val playback = vk.playback(video.id)
        val source = playback.sources.first()
        val asVk = status(source.url, source.userAgent!!)
        println("LIVE vk playback '${playback.item.title}' by '${playback.item.channel.name}': ${source.type} vk=$asVk browser=${status(source.url, USER_AGENT)}")
        assertEquals(SourceType.HLS, source.type)
        assertEquals(200, asVk)

        val saves = vk.downloads(video.id)
        val first = status(saves.first().fileUrl!!, saves.first().userAgent!!, range = true)
        println("LIVE vk downloads: ${saves.map { it.label }} first=$first")
        assertEquals(206, first)
    }

    @Test fun channelsAndComments() = runBlocking {
        val vk = VkPlatform(client)
        val evgen = vk.channel("eugenbro")
        println("LIVE vk channel: $evgen about=${vk.about(evgen.id)?.take(40)}")
        assertEquals("-90199118", evgen.id)
        val latest = vk.latest(evgen)
        val videos = vk.channelItems(evgen.id, ChannelTab.VIDEOS)
        val more = vk.channelItems(evgen.id, ChannelTab.VIDEOS, videos.next)
        println("LIVE vk uploads: latest=${latest.size} first='${latest.firstOrNull()?.title}' page=${videos.items.size} next=${videos.next} page2=${more.items.size}")
        assertTrue(latest.isNotEmpty() && latest.first().channel.name == evgen.name)
        assertTrue(more.items.isNotEmpty() && more.items.first().id != videos.items.first().id)

        val comments = vk.comments("-90199118_456240921")
        println("LIVE vk comments: ${comments.items.size} next=${comments.next} first='${comments.items.firstOrNull()?.let { "${it.author}: ${it.text.take(30)}" }}'")
        assertTrue(comments.items.isNotEmpty() && comments.items.first().author.isNotBlank())

        val person = vk.channel("1")
        println("LIVE vk person: $person")
        assertTrue(person.name.isNotBlank())
        val linked = vk.channel("club90199118")
        assertEquals("-90199118", linked.id)
        val missing = runCatching { vk.channel("no_such_channel_here_0xx") }.exceptionOrNull()
        println("LIVE vk missing channel: ${missing?.javaClass?.simpleName} ${missing?.message}")
        assertTrue(missing is dev.openstream.platform.ChannelGoneException)
    }

    @Test fun playlists() = runBlocking {
        val vk = VkPlatform(client)
        val playlists = vk.channelPlaylists("-31547740")
        println("LIVE vk playlists: ${playlists.items.size} next=${playlists.next} first=${playlists.items.firstOrNull()}")
        assertTrue(playlists.items.isNotEmpty())
        val first = playlists.items.first()
        val videos = vk.playlistItems(first)
        println("LIVE vk playlist '${first.title}': count=${first.videoCount} videos=${videos.items.size} blocked=${videos.items.count { it.blocked != null }}")
        assertEquals(minOf(first.videoCount ?: 0, 30), videos.items.size)
        val fresh = vk.playlist(first)
        println("LIVE vk playlist refreshed: $fresh")
        assertTrue(fresh.title.isNotBlank() && fresh.channel.name.isNotBlank())
    }

    @Test fun regionLocksAreSaid() = runBlocking {
        val vk = VkPlatform(client)
        val items = vk.search("фильм").items.filterIsInstance<SearchResult.OfItem>().map { it.item }
        val locked = items.filter { it.blocked != null }
        println("LIVE vk region locks: ${locked.size}/${items.size} labels=${locked.map { it.blocked }.toSet()}")
        val one = locked.firstOrNull() ?: return@runBlocking
        val thrown = runCatching { vk.playback(one.id) }.exceptionOrNull()
        println("LIVE vk locked playback: ${thrown?.message}")
        assertTrue(thrown is PlatformException && thrown.message == "한국에서는 볼 수 없는 영상입니다.")
    }
}
