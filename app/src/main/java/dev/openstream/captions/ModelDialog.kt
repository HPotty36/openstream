package dev.openstream.captions

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/** Asked once, before the first subtitles: the speech model is a large download. */
@Composable
fun ModelDialog(metered: Boolean, onDownload: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("받아쓰기 모델 받기") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("자막을 만들려면 받아쓰기 모델(약 160MB)을 먼저 받아야 합니다.")
                if (metered) Text("지금은 모바일 데이터에 연결되어 있습니다.")
            }
        },
        confirmButton = { TextButton(onClick = onDownload) { Text("받기") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

/** True on a connection that may cost money, such as mobile data. */
fun isMetered(context: Context): Boolean =
    runCatching { context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(false)
