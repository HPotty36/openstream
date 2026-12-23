package dev.openstream.captions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.openstream.library.Library
import dev.openstream.subtitles.GlossaryEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What the dialog is open for: a new entry, or the one tapped. */
private sealed interface Editing {
    data object New : Editing
    data class Old(val entry: GlossaryEntry) : Editing
}

private val DISALLOWED_TERM_CHARS = Regex("[/\\r\\n]+")
private val NEWLINES = Regex("[\\r\\n]+")

private fun cleanTerm(text: String): String = text.replace(DISALLOWED_TERM_CHARS, " ").trim()
private fun cleanNote(text: String): String = text.replace(NEWLINES, " ").trim()

/**
 * Names and words with the Korean spelling the subtitles should use. They go to the speech engine as hotwords
 * and to the translation as a list. Subtitles already made can be translated again after a change.
 */
@Composable
fun GlossaryScreen(
    library: Library,
    appScope: CoroutineScope,
    doneCount: Int,
    onRetranslate: () -> Unit,
    onBack: () -> Unit,
) {
    val changes by library.changes.collectAsState()
    var entries by remember { mutableStateOf<List<GlossaryEntry>?>(null) }
    LaunchedEffect(changes) { entries = library.glossary() }
    var editing by remember { mutableStateOf<Editing?>(null) }
    var changed by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "뒤로") }
            Text("용어집", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Button(onClick = { editing = Editing.New }) { Text("추가") }
        }
        Text(
            "선수 이름처럼 자주 틀리는 말을 등록하면 받아쓰기와 번역에 반영합니다.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        val done = if (changed) doneCount else 0
        if (done > 0) {
            Button(
                onClick = { onRetranslate(); changed = false },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text("자막 ${done}편 번역 다시 하기") }
        }
        val list = entries ?: return@Column
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("등록한 용어가 없습니다.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.ja }) { entry ->
                Column(
                    Modifier.fillMaxWidth().clickable { editing = Editing.Old(entry) }.padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text("${entry.ja} → ${entry.ko}", style = MaterialTheme.typography.bodyLarge)
                    if (entry.note.isNotBlank()) {
                        Text(entry.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    val open = editing ?: return
    val old = (open as? Editing.Old)?.entry
    EntryDialog(
        entry = old,
        onSave = { entry ->
            editing = null
            changed = true
            appScope.launch { library.replaceGlossary(old?.ja, entry) }
        },
        onDelete = if (old == null) null else ({
            editing = null
            changed = true
            appScope.launch { library.removeGlossary(old.ja) }
        }),
        onDismiss = { editing = null },
    )
}

@Composable
private fun EntryDialog(entry: GlossaryEntry?, onSave: (GlossaryEntry) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit) {
    var ja by remember(entry) { mutableStateOf(entry?.ja.orEmpty()) }
    var ko by remember(entry) { mutableStateOf(entry?.ko.orEmpty()) }
    var note by remember(entry) { mutableStateOf(entry?.note.orEmpty()) }
    val cleanedJa = cleanTerm(ja)
    val cleanedKo = cleanTerm(ko)
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(ja, { ja = it }, "일본어")
                Field(ko, { ko = it }, "한국어")
                Field(note, { note = it }, "메모")
            }
        },
        confirmButton = {
            TextButton(
                enabled = cleanedJa.isNotEmpty() && cleanedKo.isNotEmpty(),
                onClick = { onSave(GlossaryEntry(cleanedJa, cleanedKo, cleanNote(note))) },
            ) { Text("저장") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("삭제") }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        },
    )
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(8.dp),
        label = { Text(label) },
    )
}
