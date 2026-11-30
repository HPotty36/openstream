package dev.openstream.library

import dev.openstream.platform.Playlist

/**
 * Where watching a playlist goes on: the video [itemId] at [index]. [finished] means the last
 * video was seen to the end, so the next play starts over.
 */
data class PlaylistProgress(val itemId: String, val index: Int, val finished: Boolean = false)

/** A playlist kept in the library, with how far it was watched; [progress] is null before the first play. */
data class SavedPlaylist(val playlist: Playlist, val progress: PlaylistProgress?)

/**
 * Which of [ids] to go on with. The recorded video wherever it is now, since a channel adds to and
 * reorders its playlists; when it is gone, the place it had; when that is past the end, the start.
 */
fun resumeIndex(ids: List<String>, progress: PlaylistProgress?): Int {
    if (progress == null || progress.finished) return 0
    val found = ids.indexOf(progress.itemId)
    return when {
        found >= 0 -> found
        progress.index in ids.indices -> progress.index
        else -> 0
    }
}

/** The play button of a playlist page. */
fun playLabel(progress: PlaylistProgress?): String = when {
    progress == null -> "재생"
    progress.finished -> "처음부터 재생"
    else -> "이어보기 · ${progress.index + 1}번째"
}

/** How far a saved playlist was watched, for its row in the library; null when there is nothing to say. */
fun progressLabel(progress: PlaylistProgress?, count: Int?): String? = when {
    progress == null -> count?.let { "영상 ${it}개" }
    progress.finished -> "다 봄"
    count != null -> "${progress.index + 1}/$count"
    else -> "${progress.index + 1}번째"
}
