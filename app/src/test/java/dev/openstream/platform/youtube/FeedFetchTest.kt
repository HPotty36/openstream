package dev.openstream.platform.youtube

import dev.openstream.platform.PlatformException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * YouTube's feed server answers 503 now and then to a channel that is there: seen on 2026-12-23, when a refresh of
 * 195 channels listed dozens as failed and the same address answered 200 a second later.
 */
class FeedFetchTest {
    /** A client that answers with [codes] in turn, without the network, and counts what it was asked. */
    private class Answers(vararg codes: Int) {
        private val left = ArrayDeque(codes.toList())
        var asked = 0
        val waits = mutableListOf<Long>()
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            asked++
            val code = left.removeFirst()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body((if (code == 200) "<feed/>" else "").toResponseBody("text/xml".toMediaType())).build()
        }).build()
    }

    private fun fetch(answers: Answers) = runBlocking { fetchFeed(answers.client, "https://example.invalid/feed") { answers.waits += it } }

    @Test fun aFeedThatAnswersIsReadOnce() {
        val answers = Answers(200)
        assertEquals("<feed/>", fetch(answers))
        assertEquals(1, answers.asked)
        assertEquals(emptyList<Long>(), answers.waits)
    }

    @Test fun aFeedTheServerFailedOnIsAskedForAgainAfterAWait() {
        val answers = Answers(503, 503, 200)
        assertEquals("<feed/>", fetch(answers))
        assertEquals(3, answers.asked)
        assertEquals(2, answers.waits.size)
    }

    @Test fun aFeedThatKeepsFailingIsLeftToTheChannelPage() {
        val answers = Answers(503, 500, 503)
        assertNull(fetch(answers))
        assertEquals(3, answers.asked)
    }

    @Test fun aChannelWithNoFeedIsLeftToTheChannelPageAtOnce() {
        val answers = Answers(404)
        assertNull(fetch(answers))
        assertEquals(1, answers.asked)
    }

    @Test fun anAnswerThatIsNoServerFailureIsAnError() {
        val answers = Answers(403)
        assertThrows(PlatformException::class.java) { fetch(answers) }
        assertEquals(1, answers.asked)
    }
}
