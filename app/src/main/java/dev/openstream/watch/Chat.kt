package dev.openstream.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.sp
import dev.openstream.platform.words
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.openstream.platform.ChatMessage
import dev.openstream.platform.StreamItem
import dev.openstream.platform.StreamingPlatform
import dev.openstream.settings.AppSettings
import dev.openstream.translate.Translator
import dev.openstream.translate.needsTranslation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val KEPT = 300
// Chat is translated in rounds, not message by message: fewer requests, and the model sees the lines together.
private const val ROUND_MS = 3_000L
private const val ROUND_SIZE = 20

data class ChatEntry(val seq: Long, val message: ChatMessage)

/** A live broadcast's chat as it comes in, with its translations; one per broadcast, whichever layout shows it. */
class ChatState {
    private var nextSeq = 0L
    val entries = mutableStateListOf<ChatEntry>()
    var status by mutableStateOf<String?>("새 채팅을 기다리는 중입니다.")
    var translating by mutableStateOf(false)
    var translateError by mutableStateOf<String?>(null)
    val translations = mutableStateMapOf<String, String>()

    fun append(message: ChatMessage) {
        if (entries.size >= KEPT) {
            entries.removeRange(0, KEPT / 5)
            val keptWords = entries.mapTo(HashSet(entries.size)) { it.message.words }
            translations.keys.retainAll(keptWords)
        }
        entries.add(ChatEntry(nextSeq++, message))
    }
}

/**
 * Connects to [item]'s chat and keeps it while this stays composed, so turning the phone to watch full screen
 * keeps what came in so far.
 */
@Composable
fun rememberChatState(platform: StreamingPlatform, item: StreamItem, translator: Translator): ChatState {
    val state = remember(item.id) { ChatState() }
    LaunchedEffect(item.id) {
        try {
            platform.liveChat(item.id).collect { message ->
                state.status = null
                state.append(message)
            }
            state.status = "채팅이 끝났습니다."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.status = "채팅에 연결하지 못했습니다."
        }
    }
    LaunchedEffect(state, state.translating) {
        if (!state.translating) return@LaunchedEffect
        state.translateError = null
        while (true) {
            // Words only: emote names are not language, and a message of emotes has nothing to translate.
            val batch = state.entries.takeLast(ROUND_SIZE * 2).map { it.message.words }.distinct()
                .filter { needsTranslation(it) && it !in state.translations }.takeLast(ROUND_SIZE)
            if (batch.isNotEmpty()) {
                try {
                    batch.zip(translator.translate(batch)).forEach { (from, to) -> state.translations[from] = to }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Stop instead of repeating a request that keeps failing.
                    state.translateError = e.message ?: "번역하지 못했습니다."
                    state.translating = false
                    return@LaunchedEffect
                }
            }
            delay(ROUND_MS)
        }
    }
    return state
}

/**
 * The chat of a live broadcast, read-only. Follows the newest message unless the reader scrolled up.
 * With [onHide] its title row offers to put it away.
 */
@Composable
fun Chat(
    state: ChatState,
    settings: AppSettings,
    modifier: Modifier,
    onHide: (() -> Unit)? = null,
    header: @Composable () -> Unit,
) {
    val entries = state.entries
    val translations = state.translations
    val translating = state.translating
    val keyHint by settings.apiKeyHint.collectAsState()

    val list = rememberLazyListState()
    LaunchedEffect(entries.size, translations.size) {
        val lastSeen = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        // Two rows sit above the messages: the header and the title.
        if (entries.isNotEmpty() && lastSeen >= list.layoutInfo.totalItemsCount - 3) list.scrollToItem(entries.size + 1)
    }
    LazyColumn(modifier, state = list) {
        item { header() }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("채팅", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(vertical = 14.dp))
                if (keyHint != null) {
                    TextButton(onClick = { state.translating = !translating }) { Text(if (translating) "번역 끄기" else "번역 켜기") }
                }
                if (onHide != null) TextButton(onClick = onHide) { Text("숨기기") }
            }
            state.translateError?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        items(entries, key = { it.seq }) { entry ->
            val message = entry.message
            val author = MaterialTheme.colorScheme.onSurfaceVariant
            Column(Modifier.padding(horizontal = 16.dp, vertical = 3.dp)) {
                ChatLine(message, author)
                message.gifs.forEach { ChatGif(it) }
                val translated = translations[message.words]
                if (translating && translated != null && translated != message.words) {
                    Text(translated, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        state.status?.let {
            item {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** A GIF sent in chat, at a fixed height and its own width once it has loaded. */
@Composable
private fun ChatGif(url: String) {
    var ratio by remember(url) { mutableStateOf<Float?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) {
        Text(
            "GIF를 불러오지 못했습니다.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    } else {
        AsyncImage(
            model = url,
            contentDescription = "GIF",
            contentScale = ContentScale.Fit,
            onSuccess = { loaded ->
                val image = loaded.result.image
                if (image.width > 0 && image.height > 0) ratio = (image.width.toFloat() / image.height).coerceIn(0.25f, 3f)
            },
            onError = { failed = true },
            modifier = Modifier.padding(top = 4.dp).widthIn(max = 200.dp).height(112.dp).aspectRatio(ratio ?: 1f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
    }
}

/** The author, then the message, with each emote drawn where its name is. */
@Composable
private fun ChatLine(message: ChatMessage, authorColor: Color) {
    val emotes = remember(message) { message.emotes.sortedBy { it.range.first } }
    val line = remember(message, authorColor) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = authorColor, fontWeight = FontWeight.Medium)) { append(message.author) }
            append("  ")
            var last = 0
            emotes.forEach { emote ->
                if (emote.range.first < last) return@forEach
                append(message.text.substring(last, emote.range.first))
                appendInlineContent(emote.url, message.text.substring(emote.range))
                last = emote.range.last + 1
            }
            append(message.text.substring(last))
        }
    }
    // One drawing per picture; the name rides along as what a screen reader says.
    val pictures = remember(message) {
        emotes.map { it.url }.distinct().associateWith { url ->
            InlineTextContent(Placeholder(EMOTE_SIZE, EMOTE_SIZE, PlaceholderVerticalAlign.TextCenter)) { name ->
                AsyncImage(url, contentDescription = name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
    }
    Text(line, inlineContent = pictures, style = MaterialTheme.typography.bodyMedium)
}

private val EMOTE_SIZE = 22.sp
