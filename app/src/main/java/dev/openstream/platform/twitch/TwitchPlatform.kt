package dev.openstream.platform.twitch

import dev.openstream.platform.Channel
import dev.openstream.platform.ChannelGoneException
import dev.openstream.platform.ChannelTab
import dev.openstream.platform.ChatMessage
import dev.openstream.platform.chatText
import dev.openstream.platform.Comment
import dev.openstream.platform.DownloadOption
import dev.openstream.platform.ItemKind
import dev.openstream.platform.Page
import dev.openstream.platform.PlatformException
import dev.openstream.platform.PlatformId
import dev.openstream.platform.Playback
import dev.openstream.platform.SearchResult
import dev.openstream.platform.Source
import dev.openstream.platform.SourceType
import dev.openstream.platform.StreamItem
import dev.openstream.platform.StreamingPlatform
import dev.openstream.platform.executeCancellable
import dev.openstream.platform.readStringBounded
import dev.openstream.platform.youtube.USER_AGENT
import java.io.IOException
import java.time.Instant
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

// The id Twitch's own website sends; it is what lets a visitor without an account watch.
private const val CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko"
private const val USER = "id login displayName profileImageURL(width:150)"
private const val STREAM = "id title createdAt previewImageURL(width:440,height:248) game{displayName}"
private const val VIDEO = "id title lengthSeconds publishedAt previewThumbnailURL(width:440,height:248)"
private const val ACCESS = """params:{platform:"web",playerBackend:"mediaplayer",playerType:"site"}"""
private val TWITCH_LOGIN = Regex("^[a-z0-9_]{1,64}$")

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun time(text: String?): Long? = text?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

/**
 * Seen from Korea, Twitch counts a channel's past broadcasts but lists none of them. When that
 * happens the empty list says so, with the count, instead of looking like a channel without replays.
 */
internal fun hiddenNote(listed: Int, total: Int): String? =
    if (listed == 0 && total > 0) "한국에서는 트위치가 다시보기를 보여주지 않습니다. (다시보기 ${String.format(Locale.ROOT, "%,d", total)}개)" else null

/** One line of Twitch chat as a message, or null for every other kind of line. */
fun parseChatLine(line: String): ChatMessage? {
    val marker = line.indexOf(" PRIVMSG #")
    if (marker < 0) return null
    val text = line.indexOf(" :", marker).takeIf { it >= 0 }?.let { line.substring(it + 2) }?.takeIf { it.isNotBlank() } ?: return null
    val tags = if (line.startsWith("@")) {
        line.substring(1, line.indexOf(' ')).split(';').associate { it.substringBefore('=') to it.substringAfter('=', "") }
    } else {
        emptyMap()
    }
    val login = line.substring(0, marker).substringAfterLast(" :").removePrefix(":").substringBefore('!')
    // "/me" messages arrive wrapped in a control character.
    val clean = text.removePrefix("\u0001ACTION ").removeSuffix("\u0001")
    val gifs = chatGifs(tags["gifs"]?.let(::unescapeTag).orEmpty())
    val (shown, emotes) = chatText(clean, drop = gifs.map { it.first }, emotes = chatEmotes(tags["emotes"].orEmpty()))
    return ChatMessage(
        tags["id"] ?: "${login}-${text.hashCode()}",
        tags["display-name"]?.let(::unescapeTag)?.takeIf { it.isNotEmpty() } ?: login,
        shown,
        gifs.map { it.second },
        emotes,
    )
}

/**
 * The "emotes" tag: `id:start-end,start-end/id:start-end`. "default" serves the moving version of an
 * animated emote and the still one otherwise; 2.0 stays sharp at the size the chat shows it.
 */
private fun chatEmotes(tag: String): List<Pair<IntRange, String>> = tag.split('/').flatMap { entry ->
    val id = entry.substringBefore(':')
    entry.substringAfter(':', "").split(',').mapNotNull { span ->
        val start = span.substringBefore('-').toIntOrNull()
        val end = span.substringAfter('-', "").toIntOrNull()
        if (id.isEmpty() || start == null || end == null) null
        else (start..end) to "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/2.0"
    }
}

/**
 * The "gifs" tag: `start-end|id|address`, comma separated. The address is used exactly as given, as
 * Twitch asks; a new entry starts only where a comma is followed by a position, so commas in it are safe.
 */
private fun chatGifs(tag: String): List<Pair<IntRange, String>> =
    if (tag.isEmpty()) emptyList() else tag.split(Regex(",(?=\\d+-\\d+\\|)")).mapNotNull { entry ->
        val parts = entry.split('|', limit = 3)
        val start = parts.getOrNull(0)?.substringBefore('-')?.toIntOrNull()
        val end = parts.getOrNull(0)?.substringAfter('-', "")?.toIntOrNull()
        val url = parts.getOrNull(2)?.takeIf { it.startsWith("https://") }
        if (start == null || end == null || url == null || end < start) null else (start..end) to url
    }

/** IRCv3 tag values escape `;`, spaces and backslashes. */
private fun unescapeTag(value: String): String = buildString {
    var i = 0
    while (i < value.length) {
        val c = value[i]
        if (c == '\\' && i + 1 < value.length) {
            when (value[i + 1]) {
                ':' -> append(';')
                's' -> append(' ')
                'r' -> append('\r')
                'n' -> append('\n')
                else -> append(value[i + 1])
            }
            i += 2
        } else {
            append(c)
            i++
        }
    }
}

/**
 * Twitch through the API its own website uses, without an account. A channel is its login name,
 * a live broadcast is "live:<login>", a past broadcast is "video:<id>".
 */
class TwitchPlatform(private val client: OkHttpClient) : StreamingPlatform {
    override val id = PlatformId.TWITCH

    private suspend fun gql(query: String, variables: JsonObject): JsonObject {
        val body = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url("https://gql.twitch.tv/gql").post(body)
            .header("Client-ID", CLIENT_ID).header("User-Agent", USER_AGENT).build()
        val text = client.executeCancellable(request).use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.readStringBounded()
        }
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw PlatformException("Twitch가 응답하지 않습니다.") }
        return root.child("data") ?: throw PlatformException("Twitch가 응답하지 않습니다.")
    }

    private fun vars(name: String, value: String) = buildJsonObject { put(name, value) }

    private fun channelOf(user: JsonObject) =
        Channel(id, user.text("login").orEmpty(), user.text("displayName") ?: user.text("login").orEmpty(), user.text("profileImageURL"))

    private fun liveItem(stream: JsonObject, channel: Channel) = StreamItem(
        platform = id,
        id = "live:${channel.id}",
        kind = ItemKind.LIVE,
        title = stream.text("title").orEmpty(),
        channel = channel,
        thumbnailUrl = stream.text("previewImageURL"),
        publishedAt = time(stream.text("createdAt")),
    )

    private fun videoItem(video: JsonObject, channel: Channel): StreamItem? {
        val videoId = video.text("id")?.takeIf { it.isNotBlank() } ?: return null
        return StreamItem(
            platform = id,
            id = "video:$videoId",
            kind = ItemKind.VIDEO,
            title = video.text("title").orEmpty(),
            channel = channel,
            thumbnailUrl = video.text("previewThumbnailURL"),
            durationSeconds = (video["lengthSeconds"] as? JsonPrimitive)?.longOrNull,
            publishedAt = time(video.text("publishedAt")),
        )
    }

    /** Channels that are live come first, as broadcasts; then every channel that matched. */
    override suspend fun search(query: String, page: String?): Page<SearchResult> = withContext(Dispatchers.IO) {
        val data = gql(
            "query(\$q:String!){searchFor(userQuery:\$q,platform:\"web\",options:{targets:[{index:CHANNEL}]}){channels{edges{item{... on User{$USER stream{$STREAM}}}}}}}",
            vars("q", query),
        )
        val users = data.child("searchFor")?.child("channels")?.list("edges").orEmpty().mapNotNull { it.child("item") }
            .filter { it.text("login") != null }
        val live = users.mapNotNull { user -> user.child("stream")?.let { SearchResult.OfItem(liveItem(it, channelOf(user))) } }
        Page(live + users.map { SearchResult.OfChannel(channelOf(it)) })
    }

    private suspend fun user(login: String, extra: String = ""): JsonObject =
        gql("query(\$l:String!){user(login:\$l){$USER stream{$STREAM} $extra}}", vars("l", login)).child("user")
            ?: throw ChannelGoneException("Twitch에 없는 채널입니다.")

    override suspend fun channel(channelId: String): Channel = withContext(Dispatchers.IO) { channelOf(user(channelId)) }

    override suspend fun about(channelId: String): String? = withContext(Dispatchers.IO) {
        user(channelId, "description").text("description")?.takeIf { it.isNotBlank() }
    }

    private suspend fun videos(login: String, after: String?, count: Int): Pair<JsonObject, Page<StreamItem>> {
        val variables = buildJsonObject {
            put("l", login)
            put("c", count)
            if (after != null) put("a", after)
        }
        val query = if (after == null) {
            "query(\$l:String!,\$c:Int!){user(login:\$l){$USER stream{$STREAM} videos(first:\$c,sort:TIME){totalCount edges{cursor node{$VIDEO}} pageInfo{hasNextPage}}}}"
        } else {
            "query(\$l:String!,\$c:Int!,\$a:Cursor){user(login:\$l){$USER stream{$STREAM} videos(first:\$c,sort:TIME,after:\$a){totalCount edges{cursor node{$VIDEO}} pageInfo{hasNextPage}}}}"
        }
        val user = gql(query, variables).child("user") ?: throw ChannelGoneException("Twitch에 없는 채널입니다.")
        val channel = channelOf(user)
        val videos = user.child("videos")
        val edges = videos?.list("edges").orEmpty()
        val more = (videos?.child("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true
        val items = edges.mapNotNull { edge -> edge.child("node")?.let { videoItem(it, channel) } }
        val total = (videos?.get("totalCount") as? JsonPrimitive)?.intOrNull ?: 0
        // In some countries Twitch lists no past broadcasts at all and still says there are more.
        val note = if (after == null) hiddenNote(items.size, total) else null
        return user to Page(items, if (more && items.isNotEmpty()) edges.last().text("cursor") else null, note)
    }

    override suspend fun channelItems(channelId: String, tab: ChannelTab, page: String?): Page<StreamItem> =
        withContext(Dispatchers.IO) {
            when (tab) {
                ChannelTab.VIDEOS -> videos(channelId, page, 20).second
                ChannelTab.LIVE -> user(channelId).let { user -> Page(listOfNotNull(user.child("stream")?.let { liveItem(it, channelOf(user)) })) }
                ChannelTab.SHORTS -> Page(emptyList())
            }
        }

    override suspend fun latest(channel: Channel): List<StreamItem> = withContext(Dispatchers.IO) {
        val (user, page) = videos(channel.id, null, 15)
        listOfNotNull(user.child("stream")?.let { liveItem(it, channelOf(user)) }) + page.items
    }

    private fun playlist(base: okhttp3.HttpUrl, token: JsonObject?): String {
        val value = token?.text("value") ?: throw PlatformException("볼 수 없는 방송입니다.")
        val signature = token.text("signature")?.takeIf { it.isNotBlank() } ?: throw PlatformException("볼 수 없는 방송입니다.")
        return base.newBuilder()
            .addQueryParameter("sig", signature)
            .addQueryParameter("token", value)
            .addQueryParameter("allow_source", "true")
            .addQueryParameter("allow_audio_only", "true")
            .addQueryParameter("p", Random.nextInt(1_000_000).toString())
            .addQueryParameter("player", "twitchweb")
            .build()
            .toString()
    }

    override suspend fun playback(itemId: String): Playback = withContext(Dispatchers.IO) {
        if (itemId.startsWith("live:")) {
            val login = itemId.removePrefix("live:")
            val user = user(login)
            val stream = user.child("stream") ?: throw PlatformException("지금은 방송 중이 아닙니다.")
            val token = gql("query(\$l:String!){streamPlaybackAccessToken(channelName:\$l,$ACCESS){value signature}}", vars("l", login))
                .child("streamPlaybackAccessToken")
            val hlsBase = "https://usher.ttvnw.net/api/channel/hls".toHttpUrl().newBuilder()
                .addPathSegment("$login.m3u8")
                .build()
            Playback(
                liveItem(stream, channelOf(user)),
                stream.child("game")?.text("displayName").orEmpty(),
                listOf(Source(playlist(hlsBase, token), SourceType.HLS)),
            )
        } else {
            val videoId = itemId.removePrefix("video:")
            val video = gql("query(\$id:ID!){video(id:\$id){$VIDEO description owner{$USER}}}", vars("id", videoId)).child("video")
                ?: throw PlatformException("볼 수 없는 영상입니다. 이 지역에서는 Twitch 지난 방송을 볼 수 없을 수 있습니다.")
            val token = gql("query(\$id:ID!){videoPlaybackAccessToken(id:\$id,$ACCESS){value signature}}", vars("id", videoId))
                .child("videoPlaybackAccessToken")
            val item = videoItem(video, video.child("owner")?.let(::channelOf) ?: Channel(id, "", ""))
                ?: throw PlatformException("볼 수 없는 영상입니다.")
            val vodBase = "https://usher.ttvnw.net/vod".toHttpUrl().newBuilder()
                .addPathSegment("$videoId.m3u8")
                .build()
            Playback(
                item,
                video.text("description").orEmpty(),
                listOf(Source(playlist(vodBase, token), SourceType.HLS)),
            )
        }
    }

    // Twitch only hands out playlists, never a file.
    override suspend fun downloads(itemId: String): List<DownloadOption> = emptyList()

    override suspend fun comments(itemId: String, page: String?): Page<Comment> = Page(emptyList())

    override suspend fun replies(itemId: String, page: String): Page<Comment> = Page(emptyList())

    /** Chat is plain IRC over a web socket; a "justinfan" name reads without an account. */
    override fun liveChat(itemId: String): Flow<ChatMessage> = callbackFlow {
        val login = itemId.removePrefix("live:").lowercase(Locale.US)
        if (!TWITCH_LOGIN.matches(login)) {
            close(PlatformException("올바르지 않은 채널입니다."))
            return@callbackFlow
        }
        val request = Request.Builder().url("wss://irc-ws.chat.twitch.tv:443").build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("CAP REQ :twitch.tv/tags")
                webSocket.send("PASS SCHMOOPIIE")
                webSocket.send("NICK justinfan${Random.nextInt(10_000, 99_999)}")
                webSocket.send("JOIN #$login")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                text.split("\r\n").forEach { line ->
                    when {
                        line.startsWith("PING") -> {
                            val payload = line.removePrefix("PING").trimStart().ifEmpty { ":tmi.twitch.tv" }
                            webSocket.send("PONG $payload")
                        }
                        line.contains(" RECONNECT") || line == "RECONNECT" -> webSocket.close(1000, "reconnect")
                        else -> parseChatLine(line)?.let { trySend(it) }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close(t) }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { close() }
        })
        awaitClose { socket.cancel() }
    }
}
