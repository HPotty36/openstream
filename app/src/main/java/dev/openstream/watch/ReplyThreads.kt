package dev.openstream.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.openstream.platform.Comment
import dev.openstream.ui.Paged

/** Rows above the first comment: the video's header and the comments title. */
private const val ROWS_BEFORE_COMMENTS = 2

/**
 * Where comment [index] sits in the comments list. [openReplies] holds, per comment with its replies open, how
 * many replies are loaded; each open thread also has a bar above its replies and a footer below them.
 */
fun rowOfComment(index: Int, openReplies: Map<Int, Int>): Int =
    ROWS_BEFORE_COMMENTS + index + openReplies.filterKeys { it < index }.values.sumOf { it + 2 }

/**
 * The open thread whose bar is pinned at the top of the list, given the first row on screen and how far it has
 * scrolled under the top edge: from when its own bar starts to scroll away until its footer is gone.
 */
fun pinnedThread(firstRow: Int, firstRowOffset: Int, openReplies: Map<Int, Int>): Int? =
    openReplies.keys.firstOrNull { index ->
        val bar = rowOfComment(index, openReplies) + 1
        val footer = bar + openReplies.getValue(index) + 1
        (firstRow == bar && firstRowOffset > 0) || firstRow in bar + 1..footer
    }

/** Stays at the top while its replies scroll by, so the thread can be folded from anywhere in it. */
@Composable
fun ThreadBar(parent: Comment, onFold: () -> Unit) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(start = 60.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${parent.author} 댓글의 답글",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onFold) { Text("답글 접기") }
        }
        HorizontalDivider()
    }
}

/** Under the loaded replies: the next page only when asked for, and a way to fold the thread. */
@Composable
fun ReplyFooter(thread: Paged<Comment>, onFold: () -> Unit) {
    val error = thread.error
    Row(
        Modifier.fillMaxWidth().padding(start = 52.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when {
            error != null -> {
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                TextButton(onClick = thread::loadMore) { Text("다시 시도") }
            }
            thread.loading -> CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(20.dp), strokeWidth = 2.dp)
            !thread.ended -> TextButton(onClick = thread::loadMore) { Text("답글 더 보기") }
            thread.items.isEmpty() -> Text(
                "답글이 없습니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        TextButton(onClick = onFold) { Text("답글 접기") }
    }
}
