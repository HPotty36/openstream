package dev.openstream.playlist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.openstream.platform.Playlist
import dev.openstream.share.shareLink
import dev.openstream.translate.autoTranslated
import dev.openstream.ui.openOrShare
import dev.openstream.ui.thumbnailFrame

/** A playlist's picture, with how many videos it holds where a video's length would be. */
@Composable
fun PlaylistThumbnail(playlist: Playlist, modifier: Modifier = Modifier) {
    Box(modifier.thumbnailFrame(MaterialTheme.colorScheme)) {
        AsyncImage(playlist.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        playlist.videoCount?.let { count ->
            Text(
                "영상 ${count}개",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}

/** A playlist in a list: picture, title and [note] under it; [trailing] at the end, such as a delete button. */
@Composable
fun PlaylistRow(playlist: Playlist, note: String?, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().openOrShare(context, shareLink(playlist), playlist.title, onClick)
            .padding(start = 16.dp, end = if (trailing == null) 16.dp else 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        PlaylistThumbnail(playlist, Modifier.width(152.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(autoTranslated(playlist.title), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        trailing?.invoke()
    }
}

/** A playlist as a tile, for the grids of the tablet layout. */
@Composable
fun PlaylistCard(playlist: Playlist, onClick: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .openOrShare(context, shareLink(playlist), playlist.title, onClick).padding(8.dp),
    ) {
        PlaylistThumbnail(playlist, Modifier.fillMaxWidth())
        Text(
            autoTranslated(playlist.title),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
