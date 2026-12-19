package dev.openstream.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.openstream.platform.DownloadOption
import dev.openstream.platform.ItemKind
import dev.openstream.platform.StreamItem
import dev.openstream.share.share
import dev.openstream.share.shareLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the menu of a video in a list can do; the app supplies it once, at the top. */
class ItemActions(
    val isLater: suspend (StreamItem) -> Boolean,
    val setLater: (StreamItem, Boolean) -> Unit,
    val downloadOptions: suspend (StreamItem) -> List<DownloadOption>,
    val download: (StreamItem, DownloadOption) -> Unit,
)

val LocalItemActions = staticCompositionLocalOf<ItemActions?> { null }

/** The sheet a long press on a video opens: keep it for later, save it to the phone, share it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemMenu(item: StreamItem, actions: ItemActions, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val later by produceState<Boolean?>(null, item) { value = actions.isLater(item) }
    var picking by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<List<DownloadOption>?>(null) }
    var failed by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                dev.openstream.translate.autoTranslated(item.title),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            if (!picking) {
                later?.let { saved ->
                    MenuRow(
                        if (saved) Icons.Outlined.BookmarkRemove else Icons.Outlined.BookmarkAdd,
                        if (saved) "나중에 볼 동영상에서 삭제" else "나중에 볼 동영상에 저장",
                    ) {
                        actions.setLater(item, !saved)
                        onDismiss()
                    }
                }
                // A live broadcast has no file to save.
                if (item.kind != ItemKind.LIVE) MenuRow(Icons.Outlined.Download, "다운로드") {
                    picking = true
                    scope.launch {
                        options = try {
                            actions.downloadOptions(item)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failed = true
                            null
                        }
                    }
                }
                shareLink(item)?.let { link -> MenuRow(Icons.Outlined.Share, "공유") { context.share(link, item.title); onDismiss() } }
            } else {
                MenuRow(Icons.AutoMirrored.Outlined.ArrowBack, "다운로드") { picking = false; options = null; failed = false }
                val list = options
                when {
                    failed -> Note("불러오지 못했습니다")
                    list == null -> Note("불러오는 중")
                    list.isEmpty() -> Note("저장할 수 있는 형식이 없습니다")
                    else -> list.forEach { option -> MenuRow(null, option.label) { actions.download(item, option); onDismiss() } }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(icon: ImageVector?, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null) else Spacer(Modifier.width(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 68.dp, end = 24.dp, top = 14.dp, bottom = 14.dp),
    )
}
