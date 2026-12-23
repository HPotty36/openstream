package dev.openstream.platform

import java.net.URI
import kotlinx.coroutines.flow.Flow

enum class PlatformId(val id: String, val label: String) {
    YOUTUBE("youtube", "YouTube"),
    CHZZK("chzzk", "치지직"),
    TWITCH("twitch", "Twitch"),
    VK("vk", "VK"),
}

/** Which platform a pasted or shared link belongs to, or null when it is none of ours. */
fun platformOfUrl(url: String): PlatformId? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
    return when {
        host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") -> PlatformId.YOUTUBE
        host == "chzzk.naver.com" -> PlatformId.CHZZK
        host == "twitch.tv" || host.endsWith(".twitch.tv") -> PlatformId.TWITCH
        host == "vk.com" || host == "vk.ru" || host == "vkvideo.ru" -> PlatformId.VK
        else -> null
    }
}

/** [id] is whatever the platform needs to find the channel again; for YouTube it is the channel's address. */
data class Channel(
    val platform: PlatformId,
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
)

enum class ItemKind { VIDEO, SHORT, LIVE }

/** One thing to watch: an upload, a short, a live broadcast or its replay. */
data class StreamItem(
    val platform: PlatformId,
    val id: String,
    val kind: ItemKind,
    val title: String,
    val channel: Channel,
    val thumbnailUrl: String? = null,
    val durationSeconds: Long? = null,
    /** Epoch milliseconds; null when the platform only says something like "3 days ago". */
    val publishedAt: Long? = null,
    /** The platform's own wording of the date, such as "3일 전". */
    val publishedText: String? = null,
    val ageRestricted: Boolean = false,
    /** Why it cannot be watched from here, such as a region lock; shown under the title. Null when it plays. */
    val blocked: String? = null,
)

/**
 * [next] goes back into the same call for the following page; null on the last one.
 * [note] says why a list is empty, when the platform tells.
 */
data class Page<T>(val items: List<T>, val next: String? = null, val note: String? = null)

/** A list of videos a channel put together. [videoCount] is null when the platform does not say. */
data class Playlist(
    val platform: PlatformId,
    val id: String,
    val title: String,
    val channel: Channel,
    val thumbnailUrl: String? = null,
    val videoCount: Int? = null,
)

sealed interface SearchResult {
    data class OfChannel(val channel: Channel) : SearchResult
    data class OfItem(val item: StreamItem) : SearchResult
}

enum class ChannelTab { VIDEOS, SHORTS, LIVE }

enum class SourceType { PROGRESSIVE, HLS, DASH }

/**
 * A playable source. [audioUrl] is set when video and sound arrive as two streams.
 * [userAgent] replaces the app's own on every request for it, for servers that refuse a browser's.
 */
data class Source(
    val url: String,
    val type: SourceType,
    val height: Int? = null,
    val fps: Int? = null,
    val audioUrl: String? = null,
    val userAgent: String? = null,
)

/** [sources] are ordered best first. */
data class Playback(
    val item: StreamItem,
    val description: String,
    val sources: List<Source>,
    /** The parts the uploader marked; empty when there are none, or when only the description lists them. */
    val chapters: List<Chapter> = emptyList(),
)

/** One part of a video, from [startMs] until the next one starts. */
data class Chapter(val startMs: Long, val title: String, val thumbnailUrl: String? = null)

data class Comment(
    val id: String,
    val author: String,
    val text: String,
    val authorAvatarUrl: String? = null,
    val publishedAt: Long? = null,
    val publishedText: String? = null,
    val likeCount: Int? = null,
    val pinned: Boolean = false,
    val replyCount: Int = 0,
    /** Goes into [StreamingPlatform.replies]; null when there are none to load. */
    val repliesPage: String? = null,
    /** A GIF attached to the comment. */
    val image: CommentImage? = null,
)

/** A picture in a comment, usually an animated WebP, with the size it was made at. */
data class CommentImage(val url: String, val width: Int, val height: Int)

/**
 * One way to save an item: an MP4 picture stream with an AAC sound stream, which every phone can
 * put together and play. [videoUrl] is null for sound only.
 */
data class DownloadOption(
    val label: String,
    val videoUrl: String?,
    val audioUrl: String?,
    /** A file that is already complete and only has to be fetched; then the other two are unused. */
    val fileUrl: String? = null,
    /** As [Source.userAgent]. */
    val userAgent: String? = null,
)

/** Something the platform refuses or cannot do, worded for the person watching. */
open class PlatformException(message: String) : Exception(message)

/** The channel is no longer there: deleted, terminated or renamed away. [message] says why when the platform did. */
class ChannelGoneException(message: String) : PlatformException(message)

/**
 * [gifs]: addresses of GIFs sent with the message; their labels are left out of [text].
 * [emotes]: pictures that stand in for parts of [text], where their names are.
 */
data class ChatMessage(
    val id: String,
    val author: String,
    val text: String,
    val gifs: List<String> = emptyList(),
    val emotes: List<ChatEmote> = emptyList(),
)

/** An emote or emoji: [range] of the message's text (its name) shows as the picture at [url]. */
data class ChatEmote(val range: IntRange, val url: String)

/**
 * What every platform has to answer. The screens and the translator only know this interface,
 * so a new platform is one more implementation and nothing else. No call here needs an account.
 */
interface StreamingPlatform {
    val id: PlatformId

    /** Shorts are left out of search results; they show on a channel's own page and in the feed. */
    suspend fun search(query: String, page: String? = null): Page<SearchResult>

    suspend fun channel(channelId: String): Channel

    /** The channel's own description; null when it has none. */
    suspend fun about(channelId: String): String?

    suspend fun channelItems(channelId: String, tab: ChannelTab, page: String? = null): Page<StreamItem>

    /** The tabs a channel page offers here, in order. */
    val channelTabs: List<ChannelTab> get() = listOf(ChannelTab.VIDEOS, ChannelTab.LIVE)

    /** Whether channels here have playlists to show; the channel page offers the tab only then. */
    val hasPlaylists: Boolean get() = false

    suspend fun channelPlaylists(channelId: String, page: String? = null): Page<Playlist> = Page(emptyList())

    /** [playlist] as the platform has it now: its title, count and picture may have changed since it was saved. */
    suspend fun playlist(playlist: Playlist): Playlist = playlist

    /** The playlist's videos in its own order. */
    suspend fun playlistItems(playlist: Playlist, page: String? = null): Page<StreamItem> = Page(emptyList())

    /** The channel's newest uploads in one cheap request; this is what the subscription feed is built from. */
    suspend fun latest(channel: Channel): List<StreamItem>

    suspend fun playback(itemId: String): Playback

    /** What can be saved to a file, best first; the last entry is sound only. Empty when nothing can. */
    suspend fun downloads(itemId: String): List<DownloadOption>

    /** Comments under an upload. Platforms without them return an empty page. */
    suspend fun comments(itemId: String, page: String? = null): Page<Comment>

    suspend fun replies(itemId: String, page: String): Page<Comment>

    /** Read-only chat of a live broadcast; the flow ends when the broadcast does. */
    fun liveChat(itemId: String): Flow<ChatMessage>
}
