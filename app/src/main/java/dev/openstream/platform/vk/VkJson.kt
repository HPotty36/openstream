package dev.openstream.platform.vk

import dev.openstream.platform.Channel
import dev.openstream.platform.Comment
import dev.openstream.platform.DownloadOption
import dev.openstream.platform.ItemKind
import dev.openstream.platform.Page
import dev.openstream.platform.PlatformException
import dev.openstream.platform.PlatformId
import dev.openstream.platform.Playback
import dev.openstream.platform.Playlist
import dev.openstream.platform.Source
import dev.openstream.platform.SourceType
import dev.openstream.platform.StreamItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Under the title of a video VK will not play in Korea. */
internal const val REGION_BLOCKED = "한국에서 볼 수 없음"

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonElement?.objects(): List<JsonObject> = (this as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
internal fun JsonObject.list(key: String): List<JsonObject> = this[key].objects()

private val MP4 = Regex("mp4_(\\d+)")
// "[id5|Ира]" and "[club7|Клуб]": a mention, shown as its name.
private val MENTION = Regex("\\[(?:id|club|public|event)\\d+\\|([^\\]]*)]")

/** A community as a channel: its id made negative, the way `owner_id` names it. */
internal fun vkCommunity(group: JsonObject): Channel? =
    group.long("id")?.let { Channel(PlatformId.VK, "-$it", group.text("name").orEmpty(), group.text("photo_200")) }

private fun JsonObject.fullName(): String =
    listOfNotNull(text("first_name"), text("last_name")).filter { it.isNotBlank() }.joinToString(" ")

/** A person as a channel, under their own id. */
internal fun vkPerson(person: JsonObject): Channel? =
    person.long("id")?.let { Channel(PlatformId.VK, "$it", person.fullName(), person.text("photo_200")) }

/** A community under its negative id, a person under their own, as `owner_id` and `from_id` name them. */
internal fun vkOwners(response: JsonObject): Map<Long, Channel> =
    (response.list("groups").mapNotNull(::vkCommunity) + response.list("profiles").mapNotNull(::vkPerson))
        .associateBy { it.id.toLong() }

/** The widest picture up to 800 px across, which fills a card without fetching a full frame; else the smallest. */
private fun picture(images: List<JsonObject>): String? {
    val sized = images.mapNotNull { image -> image.text("url")?.let { it to (image.long("width") ?: 0L) } }
    return (sized.filter { it.second <= 800 }.maxByOrNull { it.second } ?: sized.minByOrNull { it.second })?.first
}

/** Why VK will not play it here: a region lock in our words, anything else in VK's. */
private fun blocked(video: JsonObject): String? {
    val title = video.child("restriction")?.text("title") ?: return null
    val lowered = title.lowercase()
    return if ("регион" in lowered || "region" in lowered || "country" in lowered) REGION_BLOCKED else title
}

internal fun vkItem(video: JsonObject, owners: Map<Long, Channel>): StreamItem? {
    val owner = video.long("owner_id") ?: return null
    val id = video.long("id") ?: return null
    return StreamItem(
        platform = PlatformId.VK,
        id = "${owner}_$id",
        // Ended broadcasts stay as videos; VK's live broadcasts are a separate service now.
        kind = if (video.text("live_status") == "started") ItemKind.LIVE else ItemKind.VIDEO,
        title = video.text("title").orEmpty(),
        channel = owners[owner] ?: Channel(PlatformId.VK, "$owner", ""),
        thumbnailUrl = picture(video.list("image")),
        durationSeconds = video.long("duration")?.takeIf { it > 0 },
        publishedAt = video.long("date")?.takeIf { it > 0 }?.times(1000),
        blocked = blocked(video),
    )
}

/** The page after [offset] when [shown] more came and [total] says there are still others. */
private fun nextOffset(offset: Int, shown: Int, total: Long?): String? =
    if (shown > 0 && total != null && offset + shown < total) (offset + shown).toString() else null

/** A `video.get` list: a channel's uploads or a playlist's videos, with their owners alongside. */
internal fun vkList(response: JsonObject, offset: Int): Page<StreamItem> {
    val owners = vkOwners(response)
    val items = response.list("items")
    return Page(items.mapNotNull { vkItem(it, owners) }, nextOffset(offset, items.size, response.long("count")))
}

/** The first section of a catalog answer: a search's or `catalog.getSection`'s. */
private fun section(response: JsonObject): JsonObject? =
    response.child("catalog")?.list("sections")?.firstOrNull() ?: response.child("section")

/**
 * The videos of a search, in the order of its video block. The next page is "<section id>|<next_from>"
 * for `catalog.getSection`.
 */
internal fun vkCatalog(response: JsonObject): Page<StreamItem> {
    val section = section(response) ?: return Page(emptyList())
    val owners = vkOwners(response)
    val byId = response.list("catalog_videos").mapNotNull { it.child("video") }
        .associateBy { "${it.long("owner_id")}_${it.long("id")}" }
    val order = section.list("blocks").firstOrNull { it.text("data_type") == "catalog_videos" }
        ?.get("videos_ids").let { it as? JsonArray }.orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val items = order.mapNotNull { id -> byId[id]?.let { vkItem(it, owners) } }
    val sectionId = section.text("id")?.takeIf { it.isNotEmpty() }
    val next = if (sectionId != null) section.text("next_from")?.takeIf { it.isNotEmpty() }?.let { "$sectionId|$it" } else null
    return Page(items, next)
}

/** The channels a search found, in its order; those it does not describe are left out. */
internal fun vkAuthors(response: JsonObject): List<Channel> {
    val owners = vkOwners(response)
    val block = section(response)?.list("blocks")?.firstOrNull { it.text("data_type") == "search_authors" } ?: return emptyList()
    return block.list("search_author_items").mapNotNull { author -> author.long("id")?.let(owners::get) }
}

/**
 * Comments, newest first. VK keeps them in one level, a reply being an ordinary comment that names who it
 * answers; the name stays, the markup around it goes. A sticker alone has no words and is left out.
 */
internal fun vkComments(response: JsonObject, offset: Int): Page<Comment> {
    val authors = response.list("groups").mapNotNull { group ->
        group.long("id")?.let { -it to (group.text("name").orEmpty() to group.text("photo_100")) }
    }.toMap() + response.list("profiles").mapNotNull { person ->
        person.long("id")?.let { it to (person.fullName() to person.text("photo_100")) }
    }.toMap()
    val items = response.list("items")
    val comments = items.mapNotNull { comment ->
        val text = comment.text("text")?.replace(MENTION, "$1")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val (name, avatar) = authors[comment.long("from_id")] ?: ("" to null)
        Comment(
            id = comment.long("id")?.toString() ?: return@mapNotNull null,
            author = name,
            text = text,
            authorAvatarUrl = avatar,
            publishedAt = comment.long("date")?.times(1000),
            likeCount = (comment.child("likes")?.get("count") as? JsonPrimitive)?.intOrNull,
        )
    }
    return Page(comments, nextOffset(offset, items.size, response.long("current_level_count") ?: response.long("count")))
}

/** A channel's playlists ("albums" to VK); one is "<owner>_<album>". */
internal fun vkPlaylists(response: JsonObject, channel: Channel, offset: Int): Page<Playlist> {
    val items = response.list("items")
    val playlists = items.mapNotNull { album -> vkPlaylistOf(album, Playlist(PlatformId.VK, "", "", channel)).takeIf { it.id.isNotEmpty() } }
    return Page(playlists, nextOffset(offset, items.size, response.long("count")))
}

/** [playlist] with what [album] says of it now. */
internal fun vkPlaylistOf(album: JsonObject, playlist: Playlist): Playlist {
    val owner = album.long("owner_id")
    val id = album.long("id")
    return playlist.copy(
        id = if (owner != null && id != null) "${owner}_$id" else playlist.id,
        title = album.text("title") ?: playlist.title,
        thumbnailUrl = picture(album.list("image")) ?: playlist.thumbnailUrl,
        videoCount = (album["count"] as? JsonPrimitive)?.intOrNull ?: playlist.videoCount,
    )
}

/** The complete MP4s, tallest first, each with its height. */
private fun mp4s(video: JsonObject): List<Pair<Int, String>> =
    video.child("files")?.mapNotNull { (key, value) ->
        val height = MP4.matchEntire(key)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
        (value as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://", ignoreCase = true) }?.let { height to it }
    }.orEmpty().sortedByDescending { it.first }

/** HLS when VK offers it, where the quality menu reads its levels; else the MP4s, best first. */
internal fun vkPlayback(video: JsonObject, owners: Map<Long, Channel>): Playback {
    val item = vkItem(video, owners) ?: throw PlatformException("삭제되었거나 볼 수 없는 영상입니다.")
    item.blocked?.let { throw PlatformException(if (it == REGION_BLOCKED) "한국에서는 볼 수 없는 영상입니다." else it) }
    val files = video.child("files")
    val hls = (files?.text("hls") ?: files?.text("hls_live")?.takeIf { item.kind == ItemKind.LIVE })
        ?.takeIf { it.startsWith("https://", ignoreCase = true) }
    val sources = if (hls != null) {
        listOf(Source(hls, SourceType.HLS, userAgent = VK_AGENT))
    } else {
        mp4s(video).map { (height, url) -> Source(url, SourceType.PROGRESSIVE, height = height, userAgent = VK_AGENT) }
    }
    if (sources.isEmpty()) throw PlatformException("재생 주소를 찾지 못했습니다.")
    return Playback(item, video.text("description").orEmpty(), sources)
}

/** One complete file per height, best first; nothing for a broadcast still going. */
internal fun vkDownloads(video: JsonObject): List<DownloadOption> =
    if (video.text("live_status") == "started") emptyList()
    else mp4s(video).map { (height, url) -> DownloadOption("${height}p", videoUrl = null, audioUrl = null, fileUrl = url, userAgent = VK_AGENT) }
