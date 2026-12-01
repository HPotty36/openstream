package dev.openstream.platform.vk

import dev.openstream.platform.PlatformException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VkApiTest {
    /** VK as a queue of answers, on a clock that only moves when the code waits. */
    private class Fake {
        var clock = 1_000_000_000L
        val sent = mutableListOf<Triple<Long, String, Map<String, String>>>()
        val answers = ArrayDeque<String>()
        val pauses = mutableListOf<Long>()
        val api = VkApi(
            post = { url, form -> sent += Triple(clock, url, form); answers.removeFirst() },
            now = { clock },
            pause = { pauses += it; clock += it },
            device = "DEV",
        )
        val calls get() = sent.filter { it.second.startsWith("https://api.vkvideo.ru/method/") }
        val tokenRequests get() = sent.filter { it.second == "https://api.vk.ru/method/auth.getAnonymToken" }
    }

    private fun token(name: String, expiresAt: Long = 1_000_000L + 86_400) = """{"response":{"token":"$name","expired_at":$expiresAt}}"""
    private val ok = """{"response":{"ok":1}}"""
    private fun error(code: Int, message: String = "x") = """{"error":{"error_code":$code,"error_msg":"$message"}}"""

    @Test fun fetchesTokenOnceAndSendsIt() = runBlocking {
        val vk = Fake()
        vk.answers += listOf(token("T"), ok, ok)
        vk.api.call("video.get", mapOf("videos" to "-1_2"))
        vk.api.call("groups.getById")
        assertEquals(1, vk.tokenRequests.size)
        val asked = vk.tokenRequests.single().third
        assertEquals("51552953", asked["client_id"])
        assertEquals("5.274", asked["v"])
        assertEquals("DEV", asked["device_id"])
        assertEquals(listOf("https://api.vkvideo.ru/method/video.get", "https://api.vkvideo.ru/method/groups.getById"), vk.calls.map { it.second })
        val form = vk.calls.first().third
        assertEquals(mapOf("videos" to "-1_2", "anonymous_token" to "T", "device_id" to "DEV", "lang" to "en", "v" to "5.274"), form)
    }

    @Test fun answersWithTheResponse() = runBlocking {
        val vk = Fake()
        vk.answers += listOf(token("T"), ok)
        assertEquals(JsonPrimitive(1), vk.api.call("video.get").jsonObject["ok"])
    }

    @Test fun retriesWhenTooManyRequests() = runBlocking {
        val vk = Fake()
        vk.answers += listOf(token("T"), error(6), ok)
        assertEquals(JsonPrimitive(1), vk.api.call("video.get").jsonObject["ok"])
        assertEquals(2, vk.calls.size)
        assertEquals(true, vk.pauses.any { it >= 1000 })
    }

    @Test fun givesUpAfterThreeTooManyRequests() {
        val vk = Fake()
        vk.answers += listOf(token("T"), error(6), error(6), error(6), error(6))
        val thrown = assertThrows(PlatformException::class.java) { runBlocking { vk.api.call("video.get") } }
        assertEquals("VK에 요청이 너무 많습니다. 잠시 뒤에 다시 해 보세요.", thrown.message)
        assertEquals(4, vk.calls.size)
    }

    @Test fun fetchesANewTokenWhenRefused() = runBlocking {
        val vk = Fake()
        vk.answers += listOf(token("T1"), error(5), token("T2"), ok)
        vk.api.call("video.get")
        assertEquals(2, vk.tokenRequests.size)
        assertEquals(listOf("T1", "T2"), vk.calls.map { it.third["anonymous_token"] })
    }

    @Test fun fetchesANewTokenAfterItExpires() = runBlocking {
        val vk = Fake()
        vk.answers += listOf(token("T1", expiresAt = 1_000_000L + 100), ok, token("T2"), ok)
        vk.api.call("video.get")
        vk.clock += 200_000
        vk.api.call("video.get")
        assertEquals(listOf("T1", "T2"), vk.calls.map { it.third["anonymous_token"] })
    }

    @Test fun otherErrorsAreVksOwnMessage() {
        val vk = Fake()
        vk.answers += listOf(token("T"), error(15, "Access denied"))
        val thrown = assertThrows(PlatformException::class.java) { runBlocking { vk.api.call("video.get") } }
        assertEquals("Access denied", thrown.message)
        // The platform tells a missing channel or closed comments by the number.
        assertEquals(15, (thrown as VkError).code)
    }

    // The queue spaces the starts; a call does not wait for the one before it to come back.
    @Test fun aSlowAnswerDoesNotHoldUpTheNextCall() = runBlocking {
        val release = CompletableDeferred<Unit>()
        var clock = 1_000_000_000L
        val started = mutableListOf<String>()
        val api = VkApi(
            post = { url, form ->
                if (url.endsWith("auth.getAnonymToken")) {
                    token("T")
                } else {
                    started += form.getValue("q")
                    if (form["q"] == "slow") release.await()
                    ok
                }
            },
            now = { clock },
            pause = { clock += it },
            device = "DEV",
        )
        val slow = async(start = CoroutineStart.UNDISPATCHED) { api.call("a", mapOf("q" to "slow")) }
        withTimeout(2_000) { api.call("b", mapOf("q" to "fast")) }
        assertEquals(listOf("slow", "fast"), started)
        assertTrue(slow.isActive)
        release.complete(Unit)
        slow.await()
        Unit
    }

    @Test fun spacesCallsAtMostThreeASecond() = runBlocking {
        val vk = Fake()
        vk.answers += listOf(token("T"), ok, ok, ok)
        val start = vk.clock
        repeat(3) { vk.api.call("video.get") }
        val starts = vk.calls.map { it.first - start }
        assertEquals(0L, starts[0])
        assertEquals(true, starts[1] >= 334 && starts[2] - starts[1] >= 334)
    }
}
