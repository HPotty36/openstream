package dev.openstream.download

import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.withContext
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.openstream.platform.DownloadOption
import dev.openstream.platform.StreamItem
import dev.openstream.platform.youtube.USER_AGENT
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import dev.openstream.watch.StreamRenewal
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** One download, as the list shows it. */
class DownloadTask(val title: String, val label: String, val id: String = UUID.randomUUID().toString()) {
    var progress by mutableFloatStateOf(0f)
    var finished by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}

/** A file already saved on the phone. */
data class SavedFile(val uri: Uri, val title: String, val bytes: Long, val durationMs: Long?, val audioOnly: Boolean)

// The servers slow a connection down when it asks for a whole file at once, so it is fetched in pieces.
private const val PIECE = 8L shl 20

private class TurnedAway : IOException("HTTP 403")

/** The option to fetch on a retry: the one of the same quality among [fresh], or [asked] itself when there is none. */
internal fun optionForRetry(asked: DownloadOption, fresh: List<DownloadOption>): DownloadOption =
    fresh.firstOrNull { it.label == asked.label } ?: asked

/**
 * Saves videos to the phone's Download/OpenStream folder. Runs while the app is alive;
 * a download in progress is lost when the system closes the app.
 */
class Downloads(
    private val context: Context,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val onDeleted: (Uri) -> Unit = {},
) {
    val tasks = mutableStateListOf<DownloadTask>()
    private val thumbnails = android.util.LruCache<Uri, android.graphics.Bitmap>(64)

    /** What a task was asked to fetch, kept until it is done so a failed one can be tried again. */
    private class Asked(val item: StreamItem, val option: DownloadOption, val renewal: StreamRenewal?, val fresh: (suspend () -> List<DownloadOption>)?)
    private val asked = mutableMapOf<String, Asked>()

    /**
     * [renewal] gives fresh addresses for streams the server turns away partway; null where there are none.
     * [fresh] asks the platform for the item's download options again, for a retry.
     */
    fun start(item: StreamItem, option: DownloadOption, renewal: StreamRenewal? = null, fresh: (suspend () -> List<DownloadOption>)? = null) {
        val task = DownloadTask(item.title, option.label)
        tasks.add(0, task)
        asked[task.id] = Asked(item, option, renewal, fresh)
        run(task, item, option, renewal)
    }

    /** Starts a failed download over, in its place in the list, with the addresses the platform gives now. */
    fun retry(task: DownloadTask) {
        val request = asked[task.id] ?: return
        if (task.error == null) return
        task.error = null
        task.progress = 0f
        scope.launch {
            // Without new addresses the old ones are tried; they still work when it was the network that failed.
            val options = runCatching { withContext(Dispatchers.IO) { request.fresh?.invoke() } }
                .onFailure { if (it is CancellationException) throw it }.getOrNull().orEmpty()
            run(task, request.item, optionForRetry(request.option, options), request.renewal)
        }
    }

    /** Takes a failed download off the list. */
    fun dismiss(task: DownloadTask) {
        if (task.error == null) return
        asked.remove(task.id)
        tasks.remove(task)
    }

    private fun run(task: DownloadTask, item: StreamItem, option: DownloadOption, renewal: StreamRenewal?) {
        scope.launch {
            val dir = File(context.cacheDir, "download").apply { mkdirs() }
            val id = UUID.randomUUID().toString()
            val audio = File(dir, "$id.m4a")
            val video = File(dir, "$id.video")
            val joined = File(dir, "$id.mp4")
            try {
                withContext(Dispatchers.IO) {
                    val name = item.title.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), " ").trim().take(120).ifEmpty { "video" }
                    val sound = option.audioUrl
                    val agent = option.userAgent ?: USER_AGENT
                    val report: (Float) -> Unit = { p -> scope.launch(Dispatchers.Main.immediate) { task.progress = p } }
                    if (option.fileUrl != null) {
                        fetch(option.fileUrl, joined, agent, renewal, report)
                        store(joined, "$name.mp4", "video/mp4")
                    } else if (sound == null) {
                        throw IllegalStateException("nothing to fetch")
                    } else if (option.videoUrl == null) {
                        fetch(sound, audio, agent, renewal, report)
                        store(audio, "$name.m4a", "audio/mp4")
                    } else {
                        fetch(sound, audio, agent, renewal) { report(it * 0.1f) }
                        fetch(option.videoUrl, video, agent, renewal) { report(0.1f + it * 0.85f) }
                        join(video, audio, joined)
                        store(joined, "$name.mp4", "video/mp4")
                    }
                }
                task.progress = 1f
                task.finished = true
                asked.remove(task.id)
                version++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                task.error = if (e is IOException) "받지 못했습니다. 네트워크를 확인하세요." else "파일을 만들지 못했습니다."
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    listOf(audio, video, joined).forEach { it.delete() }
                }
            }
        }
    }

    private fun fetch(url: String, target: File, agent: String, renewal: StreamRenewal?, onProgress: (Float) -> Unit) {
        var address = url
        var offset = 0L
        var total = -1L
        val buffer = ByteArray(64 shl 10)
        fun piece(at: String): Response {
            val request = Request.Builder().url(at)
                .header("Range", "bytes=$offset-${offset + PIECE - 1}")
                .header("User-Agent", agent).build()
            val response = client.newCall(request).execute()
            if (response.code == 403) {
                response.close()
                throw TurnedAway()
            }
            return response
        }
        target.outputStream().use { out ->
            while (total < 0 || offset < total) {
                // YouTube now and then hands out an address that stops after the first minute; a fresh one goes on.
                val (used, opened) = renewal?.open(address, refused = { it is TurnedAway }, open = ::piece) ?: (address to piece(address))
                address = used
                opened.use { response ->
                    if (response.code == 416 && offset > 0) {
                        total = offset
                        return@use
                    }
                    if (response.code != 206 && response.code != 200) throw IOException("HTTP ${response.code}")
                    val bodyLength = response.body.contentLength()
                    if (response.code == 206 && total < 0) {
                        val rangeTotal = response.header("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull()
                        if (rangeTotal != null && rangeTotal > 0) total = rangeTotal
                    } else if (response.code == 200 && bodyLength > 0) {
                        total = bodyLength
                    }
                    val input = response.body.byteStream()
                    var got = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        got += n
                        if (total > 0) onProgress(((offset + got).toFloat() / total).coerceAtMost(1f))
                    }
                    if (got == 0L) throw IOException("empty piece")
                    offset += got
                    if (response.code == 200) {
                        if (bodyLength > 0 && got != bodyLength) throw IOException("truncated response")
                        total = offset
                    } else if (total < 0 && got < PIECE) {
                        total = offset
                    }
                }
            }
        }
    }

    /** Puts the picture stream and the sound stream into one MP4 without re-encoding either. */
    private fun join(video: File, audio: File, target: File) {
        var muxer: MediaMuxer? = null
        val extractors = mutableListOf<MediaExtractor>()
        try {
            muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            for (file in listOf(video, audio)) {
                val extractor = MediaExtractor()
                extractors += extractor
                extractor.setDataSource(file.path)
                extractor.selectTrack(0)
            }
            val formats = extractors.map { it.getTrackFormat(0) }
            val tracks = formats.map(muxer::addTrack)
            muxer.start()
            val largest = formats.maxOf { if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0 }
            val buffer = ByteBuffer.allocate(maxOf(largest, 8 shl 20))
            val info = MediaCodec.BufferInfo()
            extractors.forEachIndexed { index, extractor ->
                while (true) {
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    var flags = 0
                    if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) flags = flags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                    info.set(0, size, extractor.sampleTime, flags)
                    muxer.writeSampleData(tracks[index], buffer, info)
                    extractor.advance()
                }
            }
            muxer.stop()
        } finally {
            extractors.forEach { runCatching { it.release() } }
            runCatching { muxer?.release() }
        }
    }

    /** Goes up whenever a file is saved or deleted, so the list of saved files knows to read again. */
    var version by mutableIntStateOf(0)
        private set

    /**
     * The files this app saved, newest first. Android shows an app only the files it made itself,
     * so files saved before a reinstall are still in the folder but not in this list.
     */
    suspend fun saved(): List<SavedFile> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext context.getExternalFilesDir("download")?.listFiles().orEmpty()
                .filter { it.extension != "srt" }
                .sortedByDescending { it.lastModified() }
                .map { SavedFile(Uri.fromFile(it), it.nameWithoutExtension, it.length(), null, it.extension == "m4a") }
        }
        val columns = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.MIME_TYPE,
        )
        val found = mutableListOf<SavedFile>()
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, columns,
            // Subtitles made for the videos sit in the same folder; only the videos and sound files are listed.
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND (${MediaStore.MediaColumns.MIME_TYPE} LIKE 'video/%' OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE 'audio/%')",
            arrayOf("Download/OpenStream%"),
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { rows ->
            while (rows.moveToNext()) {
                found += SavedFile(
                    uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, rows.getLong(0)),
                    title = rows.getString(1).orEmpty().substringBeforeLast('.'),
                    bytes = rows.getLong(2),
                    durationMs = if (rows.isNull(3)) null else rows.getLong(3).takeIf { it > 0 },
                    audioOnly = rows.getString(4).orEmpty().startsWith("audio"),
                )
            }
        }
        found
    }

    /** A still from the file, made by Android; null for sound-only files and on Android 9 and older. */
    suspend fun thumbnail(file: SavedFile): android.graphics.Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || file.audioOnly) return null
        thumbnails.get(file.uri)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(file.uri, android.util.Size(480, 270), null) }.getOrNull()
                ?.also { thumbnails.put(file.uri, it) }
        }
    }

    suspend fun delete(file: SavedFile) {
        thumbnails.remove(file.uri)
        withContext(Dispatchers.IO) {
            runCatching {
                if (file.uri.scheme == "file") File(file.uri.path!!).delete()
                else context.contentResolver.delete(file.uri, null, null)
            }
            onDeleted(file.uri)
        }
        withContext(Dispatchers.Main.immediate) { version++ }
    }

    private fun store(file: File, name: String, mime: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // Before Android 10 the shared Download folder needs a permission; the app's own folder does not.
            val dir = context.getExternalFilesDir("download") ?: throw IOException("no external download dir")
            dir.mkdirs()
            val target = uniqueFile(dir, name)
            file.copyTo(target, overwrite = false)
            return
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/OpenStream")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IllegalStateException("no place to save")
        try {
            resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val ext = if ('.' in name) ".${name.substringAfterLast('.')}" else ""
        var n = 2
        while (candidate.exists()) {
            candidate = File(dir, "$base ($n)$ext")
            n++
        }
        return candidate
    }
}
