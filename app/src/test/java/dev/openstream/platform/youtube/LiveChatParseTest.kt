package dev.openstream.platform.youtube

import dev.openstream.platform.ChatEmote
import dev.openstream.platform.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveChatParseTest {
    private fun page(vararg items: String) =
        """{"continuationContents":{"liveChatContinuation":{"continuations":[{"timedContinuationData":{"timeoutMs":3000,"continuation":"next"}}],"actions":[${
            items.joinToString(",") { """{"addChatItemAction":{"item":$it}}""" }
        }]}}}"""

    private fun text(id: String, author: String, runs: String) =
        """{"liveChatTextMessageRenderer":{"id":"$id","authorName":{"simpleText":"$author"},"message":{"runs":[$runs]}}}"""

    private val custom = """{"emoji":{"emojiId":"UCabc/xyz","shortcuts":[":yay:",":yay2:"],"isCustomEmoji":true,"image":{"thumbnails":[
        {"url":"https://yt3.ggpht.com/e=w24-h24","width":24,"height":24},{"url":"https://yt3.ggpht.com/e=w48-h48","width":48,"height":48}]}}}"""

    @Test fun aChannelsOwnEmojiIsAPictureWhereItsNameIs() {
        val parsed = parseLiveChat(page(text("1", "민수", """{"text":"나이스 "},$custom,{"text":" 굿"}""")))
        assertEquals(
            listOf(ChatMessage("1", "민수", "나이스 :yay: 굿", emotes = listOf(ChatEmote(4..8, "https://yt3.ggpht.com/e=w48-h48")))),
            parsed.messages,
        )
        assertEquals("next", parsed.next)
        assertEquals(3000L, parsed.waitMs)
    }

    @Test fun aMessageOfOnlyEmojiIsKept() {
        val parsed = parseLiveChat(page(text("1", "a", "$custom,$custom")))
        assertEquals(":yay::yay:", parsed.messages.single().text)
        assertEquals(listOf(0..4, 5..9), parsed.messages.single().emotes.map { it.range })
    }

    @Test fun anOrdinaryEmojiStaysACharacter() {
        val emoji = """{"emoji":{"emojiId":"😀","shortcuts":[":grinning_face:"],"image":{"thumbnails":[{"url":"https://fonts.gstatic.com/72.png"}]}}}"""
        val parsed = parseLiveChat(page(text("1", "a", """{"text":"ㅋㅋ"},$emoji""")))
        assertEquals(ChatMessage("1", "a", "ㅋㅋ😀"), parsed.messages.single())
    }

    @Test fun aPaidMessageIsReadWithWhatWasPaid() {
        val paid = """{"liveChatPaidMessageRenderer":{"id":"2","authorName":{"simpleText":"영희"},"purchaseAmountText":{"simpleText":"₩5,000"},
            "message":{"runs":[{"text":"화이팅 "},$custom]}}}"""
        val parsed = parseLiveChat(page(paid))
        assertEquals(
            ChatMessage("2", "영희", "₩5,000 화이팅 :yay:", emotes = listOf(ChatEmote(11..15, "https://yt3.ggpht.com/e=w48-h48"))),
            parsed.messages.single(),
        )
    }

    @Test fun aPaidMessageWithNoWordsShowsWhatWasPaid() {
        val paid = """{"liveChatPaidMessageRenderer":{"id":"2","authorName":{"simpleText":"영희"},"purchaseAmountText":{"simpleText":"₩5,000"}}}"""
        assertEquals(ChatMessage("2", "영희", "₩5,000"), parseLiveChat(page(paid)).messages.single())
    }

    @Test fun whatIsNotAMessageIsLeftOut() {
        val parsed = parseLiveChat(page("""{"liveChatViewerEngagementMessageRenderer":{"id":"x"}}""", text("1", "a", """{"text":"안녕"}""")))
        assertEquals(listOf("안녕"), parsed.messages.map { it.text })
    }
}
