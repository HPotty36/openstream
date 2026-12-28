package dev.openstream.platform.youtube

import dev.openstream.platform.Channel
import dev.openstream.platform.ItemKind
import dev.openstream.platform.PlatformId
import dev.openstream.platform.StreamItem
import dev.openstream.platform.executeCancellable
import dev.openstream.platform.readStringBounded
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/*
 * Whether a channel is on air, and with what. The channel's feed lists a broadcast like any upload, with nothing to
 * tell them apart, leaves out one that has run for weeks, and its server fails often. The channel's /live page does
 * tell, in a third of a megabyte. Two small questions tell the same: where the /live address leads (half a kilobyte:
 * to a video when there is a broadcast, on air or still to come), and whether that video is on air now (a few
 * kilobytes, asked only for a channel that has one).
 */

/** What the player endpoint said of a video. */
data class LiveAnswer(val live: Boolean, val title: String? = null, val thumbnailUrl: String? = null)

private fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

/** The video a channel's /live address leads to; null when it leads back to the channel, which is then off air. */
fun parseLiveAddress(json: String): String? =
    runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull()
        ?.child("endpoint")?.child("watchEndpoint")?.text("videoId")?.takeIf { it.isNotEmpty() }

/** Null when the answer does not describe the video: an error, a block, something that is not JSON. */
fun parseLiveAnswer(json: String): LiveAnswer? {
    val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
    val details = root.child("videoDetails") ?: return null
    val broadcast = root.child("microformat")?.child("playerMicroformatRenderer")?.child("liveBroadcastDetails")
    val thumbnail = (details.child("thumbnail")?.get("thumbnails") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        .maxByOrNull { (it["width"] as? JsonPrimitive)?.longOrNull ?: 0 }?.text("url")
    return LiveAnswer(details.flag("isLive") || broadcast?.flag("isLiveNow") == true, details.text("title"), thumbnail)
}

/** [items] with the video [videoId], which is on air, as a live item: where it is among them, or else in front. */
internal fun withLive(items: List<StreamItem>, channel: Channel, videoId: String, answer: LiveAnswer): List<StreamItem> {
    val address = "https://www.youtube.com/watch?v=$videoId"
    if (items.any { it.id == address }) return items.map { if (it.id == address) it.copy(kind = ItemKind.LIVE) else it }
    return listOf(StreamItem(PlatformId.YOUTUBE, address, ItemKind.LIVE, answer.title.orEmpty(), channel, answer.thumbnailUrl)) + items
}

/**
 * [items], a channel's newest, with its broadcast as a live item when it is on air now. [resolve] says where the
 * channel's /live address leads and [ask] whether that video is on air; either failing leaves [items] as they are.
 */
internal suspend fun liveItems(
    items: List<StreamItem>,
    channel: Channel,
    resolve: suspend () -> String?,
    ask: suspend (String) -> LiveAnswer?,
): List<StreamItem> {
    val videoId = resolve() ?: return items
    val answer = ask(videoId)?.takeIf { it.live } ?: return items
    return withLive(items, channel, videoId, answer)
}

private suspend fun post(client: OkHttpClient, endpoint: String, fill: JsonObjectBuilder.() -> Unit): String? {
    val body = buildJsonObject {
        putJsonObject("context") {
            putJsonObject("client") {
                put("clientName", "WEB")
                put("clientVersion", "2.20260101.00.00")
                put("hl", "ko")
                put("gl", "KR")
            }
        }
        fill()
    }.toString().toRequestBody("application/json".toMediaType())
    val request = Request.Builder().url("https://www.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
        .header("User-Agent", USER_AGENT).post(body).build()
    return try {
        client.executeCancellable(request).use { response -> if (response.isSuccessful) response.body.readStringBounded() else null }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

/** The video the channel at [channelAddress] is on air with or about to be; null when there is none or YouTube does not answer. */
internal suspend fun resolveLive(client: OkHttpClient, channelAddress: String): String? =
    post(client, "navigation/resolve_url") { put("url", channelAddress.trimEnd('/') + "/live") }?.let(::parseLiveAddress)

/** Asks the player endpoint about one video; null when it does not answer, for whatever reason. */
internal suspend fun askLive(client: OkHttpClient, videoId: String): LiveAnswer? =
    post(client, "player") { put("videoId", videoId) }?.let(::parseLiveAnswer)
