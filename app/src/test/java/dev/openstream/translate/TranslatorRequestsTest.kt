package dev.openstream.translate

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Stands in for the Anthropic API: [answer] turns the strings of each request into a response. */
private class FakeApi(val answer: (call: Int, texts: List<String>) -> FakeReply) {
    val calls = mutableListOf<List<String>>()
    val systems = mutableListOf<String>()
    val inFlight = AtomicInteger()
    val mostInFlight = AtomicInteger()

    fun send(request: Request): Response {
        val now = inFlight.incrementAndGet()
        mostInFlight.accumulateAndGet(now, ::maxOf)
        try {
            val buffer = Buffer().also { request.body!!.writeTo(it) }
            val json = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            val content = json.getValue("messages").jsonArray[0].jsonObject.getValue("content").jsonPrimitive.content
            val texts = Json.parseToJsonElement(content).jsonArray.map { it.jsonPrimitive.content }
            val call = synchronized(calls) { calls.add(texts); systems.add(json.getValue("system").jsonPrimitive.content); calls.size }
            Thread.sleep(30)
            val reply = answer(call, texts)
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(reply.code).message("x")
                .apply { reply.retryAfter?.let { header("retry-after", it) } }
                .body(reply.body.toResponseBody("application/json".toMediaType()))
                .build()
        } finally {
            inFlight.decrementAndGet()
        }
    }
}

private class FakeReply(val code: Int, val body: String, val retryAfter: String? = null)

private fun translated(texts: List<String>): FakeReply {
    val array = JsonArray(texts.map { JsonPrimitive(it) }).toString()
    val body = """{"content":[{"type":"text","text":${JsonPrimitive(array)}}]}"""
    return FakeReply(200, body)
}

private val rateLimited = FakeReply(429, """{"type":"error","error":{"type":"rate_limit_error","message":"slow down"}}""", retryAfter = "3")

class TranslatorRequestsTest {
    private val pauses = mutableListOf<Long>()

    private fun translator(api: FakeApi) = Translator(api::send, { "key" }, pause = { pauses += it })

    // Seen on the phone: 모두 번역 on a long comment list sent every batch at once and most came back 429.
    @Test fun aBurstOfBatchesGoesOutTwoAtATime() = runBlocking {
        val api = FakeApi { _, texts -> translated(texts.map { "번역 $it" }) }
        val translator = translator(api)
        (1..8).map { n -> async { translator.translate(listOf("comment $n")) } }.awaitAll()
        assertEquals(8, api.calls.size)
        assertTrue("at most two at once, saw ${api.mostInFlight.get()}", api.mostInFlight.get() <= 2)
    }

    @Test fun aRateLimitedRequestIsSentAgainAfterTheWaitItAsksFor() = runBlocking {
        val api = FakeApi { call, texts -> if (call == 1) rateLimited else translated(texts.map { "번역 $it" }) }
        assertEquals(listOf("번역 hello there"), translator(api).translate(listOf("hello there")))
        assertEquals(listOf(3_000L), pauses)
    }

    @Test fun aRateLimitThatDoesNotLiftGivesUpAfterThreeMoreTries() = runBlocking {
        val api = FakeApi { _, _ -> rateLimited }
        val error = assertThrows(TranslationException::class.java) { runBlocking { translator(api).translate(listOf("hello there")) } }
        assertEquals("요청 한도를 넘었습니다. 조금 뒤에 다시 시도하세요.", error.message)
        assertEquals(4, api.calls.size)
    }

    @Test fun theMonthlySpendCapIsNotRetried() = runBlocking {
        val capped = FakeReply(
            429,
            """{"type":"error","error":{"type":"rate_limit_error","message":"You have reached your API usage limits","details":{"error_code":"enforced_spend_limit_reached"}}}""",
        )
        val api = FakeApi { _, _ -> capped }
        val error = assertThrows(TranslationException::class.java) { runBlocking { translator(api).translate(listOf("hello there")) } }
        assertEquals("이번 달 API 사용 한도에 도달했습니다.", error.message)
        assertEquals(1, api.calls.size)
        assertEquals(emptyList<Long>(), pauses)
    }

    // Seen on the phone: a Turkish comment came back unchanged and showed under itself as its own translation.
    @Test fun aStringThatComesBackUntranslatedIsAskedAgainOnItsOwn() = runBlocking {
        val api = FakeApi { call, texts ->
            if (call == 1) translated(listOf("안녕하세요", texts[1])) else translated(texts.map { "다시 $it" })
        }
        val out = translator(api).translate(listOf("hello there", "Ülkemize gelip teşekkürler"))
        assertEquals(listOf("안녕하세요", "다시 Ülkemize gelip teşekkürler"), out)
        assertEquals(listOf("Ülkemize gelip teşekkürler"), api.calls[1])
    }

    // Seen on the phone: one batch of twenty comments came back with the wrong number of strings and all twenty failed.
    @Test fun aReplyWithTheWrongCountIsAskedForAgainInHalves() = runBlocking {
        val api = FakeApi { call, texts -> if (call == 1) translated(texts.drop(1).map { "번역 $it" }) else translated(texts.map { "번역 $it" }) }
        val texts = listOf("one cat", "two cats", "three cats", "four cats")
        assertEquals(texts.map { "번역 $it" }, translator(api).translate(texts))
        assertEquals(listOf(texts, texts.take(2), texts.drop(2)), api.calls)
    }

    @Test fun aSingleTextAnsweredInPiecesIsJoined() = runBlocking {
        val api = FakeApi { _, _ -> translated(listOf("첫 줄", "둘째 줄")) }
        assertEquals(listOf("첫 줄\n둘째 줄"), translator(api).translate(listOf("first line\nsecond line")))
    }

    // Seen on the phone: a Japanese title from パ・リーグTV and a Spanish one from Real Madrid both showed in Chinese.
    @Test fun aReplyInChineseIsAskedForAgainOnItsOwn() = runBlocking {
        val title = "中田翔が参戦？山口航輝の大量ホームランの裏側"
        val api = FakeApi { call, texts ->
            if (call == 1) translated(listOf("안녕하세요", "中田翔参与？山口航辉大量全垒打背后的故事")) else translated(texts.map { "나카타 쇼 참전?" })
        }
        val out = translator(api).translate(listOf("hello there", title))
        assertEquals(listOf("안녕하세요", "나카타 쇼 참전?"), out)
        assertEquals(listOf(title), api.calls[1])
    }

    @Test fun aReplyThatStaysChineseIsNotKept() = runBlocking {
        val title = "Sorteo de la Copa del Rey juvenil"
        val api = FakeApi { _, _ -> translated(listOf("西班牙国王杯青少年组冠军赛抽签")) }
        val translator = translator(api)
        assertEquals(listOf(title), translator.translate(listOf(title)))
        assertEquals(2, api.calls.size)
        translator.translate(listOf(title))
        assertEquals(4, api.calls.size)
    }

    @Test fun aChannelNameTurnedIntoChineseIsAskedForAgain() = runBlocking {
        val api = FakeApi { call, _ -> translated(listOf(if (call == 1) "珀索尔太平洋联盟TV" else "퍼솔 퍼시픽리그TV")) }
        assertEquals(listOf("퍼솔 퍼시픽리그TV"), translator(api).translate(listOf("パーソル パ・リーグTV"), TextKind.NAME))
        assertEquals(2, api.calls.size)
    }

    @Test fun aChannelNameKeptInLatinLettersIsKept() = runBlocking {
        val api = FakeApi { _, texts -> translated(texts) }
        val translator = translator(api)
        assertEquals(listOf("Fútbol Clásico"), translator.translate(listOf("Fútbol Clásico"), TextKind.NAME))
        translator.translate(listOf("Fútbol Clásico"), TextKind.NAME)
        assertEquals(1, api.calls.size)
    }

    @Test fun theInstructionsAskForKoreanInHangul() = runBlocking {
        val api = FakeApi { _, texts -> translated(texts.map { "번역" }) }
        translator(api).translate(listOf("hello there"))
        translator(api).translate(listOf("パーソル"), TextKind.NAME)
        api.systems.forEach { assertTrue(it, it.contains("never Chinese, Japanese")) }
    }

    @Test fun aStringThatStaysUntranslatedIsAskedForAgainNextTime() = runBlocking {
        val api = FakeApi { _, texts -> translated(texts) }
        val translator = translator(api)
        assertEquals(listOf("Ülkemize gelip"), translator.translate(listOf("Ülkemize gelip")))
        assertEquals(2, api.calls.size)
        translator.translate(listOf("Ülkemize gelip"))
        assertEquals(4, api.calls.size)
    }

    @Test fun overloadedAndServerErrorsAreRetried() = runBlocking {
        val api = FakeApi { call, texts ->
            when (call) {
                1 -> FakeReply(529, """{"type":"error","error":{"type":"overloaded_error","message":"overloaded"}}""")
                2 -> FakeReply(500, """{"type":"error","error":{"type":"api_error","message":"internal"}}""")
                else -> translated(texts.map { "번역 $it" })
            }
        }
        assertEquals(listOf("번역 hello there"), translator(api).translate(listOf("hello there")))
        assertEquals(3, api.calls.size)
        assertEquals(2, pauses.size)
    }
}
