package dev.openstream.platform.youtube

import dev.openstream.platform.ChannelTab
import dev.openstream.platform.SearchResult
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Talks to the real YouTube, so it only runs with -Plive=true. */
class YouTubeLiveCheck {
    private val client = OkHttpClient()

    @Before fun onlyWhenAsked() = assumeTrue(System.getProperty("live") == "true")

    private fun status(url: String): Int = client.newCall(
        Request.Builder().url(url).header("Range", "bytes=0-2047").header("User-Agent", USER_AGENT).build(),
    ).execute().use { it.code }

    @Test fun liveChatMoves() = runBlocking {
        val youtube = YouTubePlatform(client)
        val lives = youtube.search("live news").items.filterIsInstance<SearchResult.OfItem>().map { it.item }
            .filter { it.kind == dev.openstream.platform.ItemKind.LIVE }
        println("LIVE yt chat: ${lives.size} live results")
        // Not every broadcast has chat turned on, so the first one that answers counts.
        val got = lives.take(5).firstNotNullOfOrNull { live ->
            runCatching {
                kotlinx.coroutines.withTimeoutOrNull(20_000) { youtube.liveChat(live.id).take(2).toList() }
            }.getOrNull()?.takeIf { it.size == 2 }
        }
        println("LIVE yt chat messages: ${got?.map { "${it.author}: ${it.text.take(24)}" }}".replace(Regex("[^\\x20-\\x7E]"), "?"))
        assertTrue(got != null)
    }

    @Test fun playlists() = runBlocking {
        val youtube = YouTubePlatform(client)
        val channel = youtube.search("침착맨").items.filterIsInstance<SearchResult.OfChannel>().first().channel
        val playlists = youtube.channelPlaylists(channel.id)
        val ascii = Regex("[^\\x20-\\x7E]")
        println("LIVE yt playlists of ${channel.id}: ${playlists.items.size} next=${playlists.next != null} first=${playlists.items.firstOrNull()}".replace(ascii, "?"))
        assertTrue(playlists.items.isNotEmpty())
        assertTrue(playlists.items.all { it.id.startsWith("https://www.youtube.com/playlist?list=") })
        // The largest one, so a second page is likely.
        val big = playlists.items.maxBy { it.videoCount ?: 0 }
        val fresh = youtube.playlist(big)
        val first = youtube.playlistItems(big)
        println("LIVE yt playlist ${big.id}: count=${big.videoCount} fresh=${fresh.videoCount} page1=${first.items.size} next=${first.next != null}")
        assertTrue(first.items.isNotEmpty())
        if (first.next != null) {
            val second = youtube.playlistItems(big, first.next)
            println("LIVE yt playlist page2=${second.items.size}")
            assertTrue(second.items.isNotEmpty())
            assertTrue(second.items.none { item -> first.items.any { it.id == item.id } })
        }
    }

    @Test fun searchChannelPlaybackComments() = runBlocking {
        val youtube = YouTubePlatform(client)

        val results = youtube.search("NASA Artemis")
        val item = results.items.filterIsInstance<SearchResult.OfItem>().first().item
        println("LIVE search: ${results.items.size} results, next=${results.next != null}, first='${item.title}' ${item.publishedText}")
        assertTrue(youtube.search("NASA Artemis", results.next).items.isNotEmpty())

        val playback = youtube.playback(item.id)
        println("LIVE playback: " + playback.sources.joinToString { "${it.type}/${it.height}p${if (it.audioUrl != null) "+audio" else ""}" })
        val source = playback.sources.first { (it.height ?: 0) in 1..1080 }
        println("LIVE video status=${status(source.url)} audio status=${source.audioUrl?.let(::status)}")

        val comments = youtube.comments(item.id)
        println("LIVE comments: ${comments.items.size}, next=${comments.next != null}, first='${comments.items.firstOrNull()?.text?.take(60)}'")
        comments.items.firstOrNull { it.repliesPage != null }?.let {
            println("LIVE replies: ${youtube.replies(item.id, it.repliesPage!!).items.size} of ${it.replyCount}")
        }

        val zoo = youtube.comments("https://www.youtube.com/watch?v=jNQXAC9IVRw")
        println("LIVE zoo comments: ${zoo.items.size}, first='${zoo.items.firstOrNull()?.text?.take(60)}' likes=${zoo.items.firstOrNull()?.likeCount}")
        assertTrue(zoo.items.isNotEmpty())

        val channel = youtube.channel(item.channel.id)
        val videos = youtube.channelItems(channel.id, ChannelTab.VIDEOS)
        val shorts = youtube.channelItems(channel.id, ChannelTab.SHORTS)
        val live = youtube.channelItems(channel.id, ChannelTab.LIVE)
        println("LIVE channel '${channel.name}': videos=${videos.items.size} shorts=${shorts.items.size} live=${live.items.size}")
        assertTrue(videos.items.isNotEmpty())

        val latest = youtube.latest(channel)
        println("LIVE latest: ${latest.size}, shorts=${latest.count { it.kind == dev.openstream.platform.ItemKind.SHORT }}, first='${latest.firstOrNull()?.title}' at ${latest.firstOrNull()?.publishedAt}")
        assertTrue(latest.isNotEmpty() && latest.all { it.publishedAt != null && it.thumbnailUrl != null })
    }
}
