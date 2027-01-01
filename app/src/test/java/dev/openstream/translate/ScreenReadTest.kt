package dev.openstream.translate

import dev.openstream.settings.SCREEN_MODEL
import dev.openstream.subtitles.GlossaryEntry
import dev.openstream.subtitles.ScreenLine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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

class ScreenReadTest {
    private val sent = mutableListOf<JsonObject>()

    private fun translator(reply: String) = Translator(
        { request: Request ->
            sent += Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("x")
                .body("""{"content":[{"type":"text","text":${JsonPrimitive(reply)}}]}""".toResponseBody("application/json".toMediaType()))
                .build()
        },
        { "key" },
    )

    @Test fun thePicturesGoOutAsImagesWithWhatWasOnScreenBefore() = runBlocking {
        val read = translator("""[[{"ja":"速報","ko":"속보"}],[]]""")
            .readScreen(listOf(byteArrayOf(1, 2, 3), byteArrayOf(4)), listOf(ScreenLine("前", "전")), emptyList(), "試合")
        assertEquals(listOf(listOf(ScreenLine("速報", "속보")), emptyList()), read)
        val request = sent.single()
        assertEquals(SCREEN_MODEL, request.getValue("model").jsonPrimitive.content)
        val content = request.getValue("messages").jsonArray[0].jsonObject.getValue("content").jsonArray.map { it.jsonObject }
        val images = content.filter { it.getValue("type").jsonPrimitive.content == "image" }.map { it.getValue("source").jsonObject }
        assertEquals(listOf("AQID", "BA=="), images.map { it.getValue("data").jsonPrimitive.content })
        assertEquals("image/jpeg", images[0].getValue("media_type").jsonPrimitive.content)
        val asked = Json.parseToJsonElement(content.last().getValue("text").jsonPrimitive.content).jsonObject
        assertEquals("試合", asked.getValue("title").jsonPrimitive.content)
        assertEquals("前", asked.getValue("before").jsonArray[0].jsonObject.getValue("ja").jsonPrimitive.content)
    }

    @Test fun theGlossarysSpellingsAreInTheInstructions() = runBlocking {
        translator("[[]]").readScreen(listOf(byteArrayOf(1)), emptyList(), listOf(GlossaryEntry("戸郷", "도고", "")), "")
        assertTrue(sent.single().getValue("system").jsonPrimitive.content.contains("戸郷 → 도고"))
    }

    @Test fun wordsAroundTheAnswerAreLeftOut() {
        assertEquals(listOf(listOf(ScreenLine("速報", "속보"))), parseScreen("Here it is:\n```json\n[[{\"ja\":\"速報\",\"ko\":\"속보\"}]]\n```"))
    }

    @Test fun aLineWithoutKoreanIsDropped() {
        assertEquals(listOf(emptyList<ScreenLine>()), parseScreen("""[[{"ja":"速報","ko":""},{"ja":"x"}]]"""))
    }

    @Test fun anAnswerThatIsNotAListOfPicturesFails() {
        assertThrows(TranslationException::class.java) { parseScreen("I cannot read these.") }
    }
}
