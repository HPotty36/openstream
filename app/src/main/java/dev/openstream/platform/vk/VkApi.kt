package dev.openstream.platform.vk

import dev.openstream.platform.PlatformException
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** The VK Video iPhone app, as VK's API and media servers know it; they refuse a browser's User-Agent. */
internal const val VK_AGENT = "com.vk.vkvideo.prod/1955 (iPhone, iOS 16.7.15, iPhone10,4, Scale/2.0) SAK/1.135"

private const val VERSION = "5.274"
private const val TOKEN_URL = "https://api.vk.ru/method/auth.getAnonymToken"
private const val API = "https://api.vkvideo.ru/method/"
// The app's own key and secret; the token it gets with them is the one it uses while nobody is signed in.
private const val CLIENT_ID = "51552953"
private const val CLIENT_SECRET = "qgr0yWwXCrsxA1jnRtRX"
// An anonymous token may make about three calls a second.
private const val SPACING_MS = 334L
private const val BUSY_PAUSE_MS = 1000L
private const val BUSY_RETRIES = 3
private const val BUSY = "VK에 요청이 너무 많습니다. 잠시 뒤에 다시 해 보세요."

/** VK turned a call down; [code] is VK's own number for why. */
internal class VkError(val code: Int?, message: String) : PlatformException(message)

/**
 * VK's API with the token the VK Video app gets while signed out. Every call waits its turn in one queue,
 * at most three a second, so a feed refresh of many channels does not get turned away.
 * [post] sends a form and returns the answer's text.
 */
internal class VkApi(
    private val post: suspend (url: String, form: Map<String, String>) -> String,
    private val now: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val device: String = UUID.randomUUID().toString().uppercase(),
) {
    private val turn = Mutex()
    private var token: String? = null
    private var expiresAtMs = 0L
    private var lastStart: Long? = null

    /** The "response" of [method]'s answer. VK's refusals become [PlatformException]s with VK's own words. */
    suspend fun call(method: String, params: Map<String, String> = emptyMap()): JsonElement {
        var busy = 0
        var refused = false
        while (true) {
            // The queue hands out start times; the answer itself is waited for outside it.
            val form = turn.withLock {
                lastStart?.let { last -> (last + SPACING_MS - now()).takeIf { it > 0 }?.let { pause(it) } }
                // A token is taken again a minute before it runs out, so none expires halfway through a call.
                if (token == null || now() >= expiresAtMs - 60_000) fetchToken()
                lastStart = now()
                params + mapOf("anonymous_token" to token!!, "device_id" to device, "lang" to "en", "v" to VERSION)
            }
            val usedToken = form["anonymous_token"]
            val answer = runCatching { Json.parseToJsonElement(post(API + method, form)).jsonObject }
                .getOrElse { throw PlatformException("VK가 응답하지 않습니다.") }
            val error = answer["error"] as? JsonObject
                ?: return answer["response"] ?: throw PlatformException("VK가 응답하지 않습니다.")
            val message = (error["error_msg"] as? JsonPrimitive)?.contentOrNull ?: "VK가 요청을 거절했습니다."
            val code = (error["error_code"] as? JsonPrimitive)?.intOrNull
            when (code) {
                // Too many requests: everyone waits, then this call tries again.
                6 -> if (++busy > BUSY_RETRIES) throw VkError(code, BUSY) else turn.withLock { pause(BUSY_PAUSE_MS) }
                // The token was turned down: one more try with a new one.
                5 -> if (refused) throw VkError(code, message) else {
                    refused = true
                    turn.withLock { if (token == usedToken) token = null }
                }
                else -> throw VkError(code, message)
            }
        }
    }

    private suspend fun fetchToken() {
        val form = mapOf("client_id" to CLIENT_ID, "client_secret" to CLIENT_SECRET, "device_id" to device, "v" to VERSION)
        val answer = runCatching { Json.parseToJsonElement(post(TOKEN_URL, form)).jsonObject["response"] as? JsonObject }
            .getOrNull()
        val value = (answer?.get("token") as? JsonPrimitive)?.contentOrNull ?: throw PlatformException("VK에 연결하지 못했습니다.")
        token = value
        expiresAtMs = ((answer["expired_at"] as? JsonPrimitive)?.longOrNull ?: 0L) * 1000
    }
}
