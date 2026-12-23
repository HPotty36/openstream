package dev.openstream.platform.vk

import dev.openstream.platform.Channel
import dev.openstream.platform.ChannelGoneException
import dev.openstream.platform.ChannelTab
import dev.openstream.platform.ChatMessage
import dev.openstream.platform.Comment
import dev.openstream.platform.DownloadOption
import dev.openstream.platform.Page
import dev.openstream.platform.PlatformException
import dev.openstream.platform.PlatformId
import dev.openstream.platform.Playback
import dev.openstream.platform.Playlist
import dev.openstream.platform.SearchResult
import dev.openstream.platform.StreamItem
import dev.openstream.platform.StreamingPlatform
import dev.openstream.platform.executeCancellable
import dev.openstream.platform.readStringBounded
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

private const val PAGE = 30
private val NUMBER = Regex("-?\\d+")
private const val NO_CHANNEL = "VK에 없는 채널입니다."
private const val NO_VIDEO = "삭제되었거나 볼 수 없는 영상입니다."
private const val CACHE_TTL_MS = 15 * 60_000L
private const val MAX_CHANNELS = 100
// Access denied, and comments closed on this video.
private val COMMENTS_CLOSED = setOf(15, 801)
// A community or person id VK does not know.
private val NOT_FOUND = setOf(100, 113)

/**
 * VK Video through the API its iPhone app uses while signed out (see [VkApi]). Nothing here needs an account.
 * A channel is its owner id ("-90199118" a community, "1" a person), a video "<owner>_<id>",
 * a playlist "<owner>_<album>". VK's live broadcasts are a separate service and are not here.
 */
class VkPlatform(private val client: OkHttpClient) : StreamingPlatform {
    override val id = PlatformId.VK

    private val api = VkApi(post = { url, form -> withContext(Dispatchers.IO) { send(url, form) } })

    // Channels already looked up, bounded with a TTL so stale data and heap do not grow forever.
    private val channels = object : LinkedHashMap<String, Pair<Channel, Long>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Channel, Long>>?) = size > MAX_CHANNELS
    }

    private suspend fun send(url: String, form: Map<String, String>): String {
        val body = FormBody.Builder().apply { form.forEach { (key, value) -> add(key, value) } }.build()
        val request = Request.Builder().url(url).post(body).header("User-Agent", VK_AGENT).build()
        return client.executeCancellable(request).use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.readStringBounded()
        }
    }

    private suspend fun answer(method: String, params: Map<String, String>): JsonObject =
        api.call(method, params) as? JsonObject ?: JsonObject(emptyMap())

    override suspend fun search(query: String, page: String?): Page<SearchResult> {
        if (page != null) {
            val (section, from) = page.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            val videos = vkCatalog(answer("catalog.getSection", mapOf("section_id" to section, "start_from" to from)))
            return Page(videos.items.map(SearchResult::OfItem), videos.next)
        }
        val authors = vkAuthors(answer("catalog.getVideoSearch", mapOf("q" to query, "content_type" to "author"))).take(3)
        val videos = vkCatalog(answer("catalog.getVideoSearch", mapOf("q" to query)))
        return Page(authors.map(SearchResult::OfChannel) + videos.items.map(SearchResult::OfItem), videos.next)
    }

    /** The owner id behind a screen name such as "eugenbro" or "club90199118". */
    private suspend fun resolve(name: String): String {
        val found = api.call("utils.resolveScreenName", mapOf("screen_name" to name)) as? JsonObject
        val number = found?.long("object_id") ?: throw ChannelGoneException(NO_CHANNEL)
        return when (found.text("type")) {
            "user" -> "$number"
            "group", "page", "event" -> "-$number"
            else -> throw ChannelGoneException(NO_CHANNEL)
        }
    }

    /** The channel and what it says about itself. */
    private suspend fun describe(channelId: String): Pair<Channel, String?> {
        val number = channelId.takeIf(NUMBER::matches)?.toLongOrNull() ?: return describe(resolve(channelId))
        val entry: JsonObject = try {
            if (number < 0) {
                val answer = api.call("groups.getById", mapOf("group_ids" to "${-number}", "fields" to "photo_200,description"))
                ((answer as? JsonObject)?.list("groups") ?: answer.objects()).firstOrNull()
            } else {
                api.call("users.get", mapOf("user_ids" to "$number", "fields" to "photo_200,about,status")).objects().firstOrNull()
            }
        } catch (e: VkError) {
            if (e.code in NOT_FOUND) throw ChannelGoneException(NO_CHANNEL) else throw e
        } ?: throw ChannelGoneException(NO_CHANNEL)
        // A deleted or banned community or person still answers, marked as such.
        if (entry.text("deactivated") != null) throw ChannelGoneException(NO_CHANNEL)
        val channel = (if (number < 0) vkCommunity(entry) else vkPerson(entry)) ?: throw ChannelGoneException(NO_CHANNEL)
        val about = entry.text("description") ?: entry.text("about")?.takeIf { it.isNotBlank() } ?: entry.text("status")
        return channel to about
    }

    override suspend fun channel(channelId: String): Channel {
        val now = System.currentTimeMillis()
        synchronized(channels) {
            channels[channelId]?.takeIf { now - it.second < CACHE_TTL_MS }?.first
        }?.let { return it }
        return describe(channelId).first.also {
            synchronized(channels) {
                channels[channelId] = it to now
                channels[it.id] = it to now
            }
        }
    }

    override suspend fun about(channelId: String): String? = describe(channelId).second?.takeIf { it.isNotBlank() }

    /** The numeric owner id, also when a channel came in by its screen name. */
    private suspend fun owner(channelId: String): String = if (NUMBER.matches(channelId)) channelId else channel(channelId).id

    private suspend fun uploads(channelId: String, page: String?): Page<StreamItem> {
        val offset = page?.toIntOrNull() ?: 0
        val params = mapOf("owner_id" to owner(channelId), "count" to "$PAGE", "offset" to "$offset", "extended" to "1")
        return vkList(answer("video.get", params), offset)
    }

    override val channelTabs = listOf(ChannelTab.VIDEOS)

    override suspend fun channelItems(channelId: String, tab: ChannelTab, page: String?): Page<StreamItem> =
        if (tab == ChannelTab.VIDEOS) uploads(channelId, page) else Page(emptyList())

    override suspend fun latest(channel: Channel): List<StreamItem> = uploads(channel.id, null).items

    override val hasPlaylists = true

    override suspend fun channelPlaylists(channelId: String, page: String?): Page<Playlist> {
        val channel = channel(channelId)
        val offset = page?.toIntOrNull() ?: 0
        val params = mapOf("owner_id" to channel.id, "count" to "$PAGE", "offset" to "$offset", "extended" to "1")
        return vkPlaylists(answer("video.getAlbums", params), channel, offset)
    }

    /** "<owner>_<album>" as its two numbers. */
    private fun parts(id: String): Pair<String, String> = id.substringBeforeLast('_') to id.substringAfterLast('_')

    override suspend fun playlist(playlist: Playlist): Playlist {
        val (owner, album) = parts(playlist.id)
        return vkPlaylistOf(answer("video.getAlbumById", mapOf("owner_id" to owner, "album_id" to album)), playlist)
    }

    override suspend fun playlistItems(playlist: Playlist, page: String?): Page<StreamItem> {
        val (owner, album) = parts(playlist.id)
        val offset = page?.toIntOrNull() ?: 0
        val params = mapOf("owner_id" to owner, "album_id" to album, "count" to "$PAGE", "offset" to "$offset", "extended" to "1")
        return vkList(answer("video.get", params), offset)
    }

    /** The video with its files, and the owners its answer describes. */
    private suspend fun video(itemId: String): Pair<JsonObject, JsonObject> {
        val response = answer("video.get", mapOf("videos" to itemId, "extended" to "1"))
        val video = response.list("items").firstOrNull() ?: throw PlatformException(NO_VIDEO)
        return video to response
    }

    override suspend fun playback(itemId: String): Playback {
        val (video, response) = video(itemId)
        return vkPlayback(video, vkOwners(response))
    }

    override suspend fun downloads(itemId: String): List<DownloadOption> = vkDownloads(video(itemId).first)

    override suspend fun comments(itemId: String, page: String?): Page<Comment> {
        val (owner, video) = parts(itemId)
        val offset = page?.toIntOrNull() ?: 0
        val params = mapOf(
            "owner_id" to owner, "video_id" to video, "count" to "$PAGE", "offset" to "$offset",
            "sort" to "desc", "extended" to "1", "need_likes" to "1", "fields" to "photo_100",
        )
        return try {
            vkComments(answer("video.getComments", params), offset)
        } catch (e: VkError) {
            // Closed comments are an empty list, as on the other platforms.
            if (e.code in COMMENTS_CLOSED) Page(emptyList()) else throw e
        }
    }

    // Every comment comes in the one list.
    override suspend fun replies(itemId: String, page: String): Page<Comment> = Page(emptyList())

    override fun liveChat(itemId: String): Flow<ChatMessage> = emptyFlow()
}
