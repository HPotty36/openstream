package dev.openstream.captions

import androidx.annotation.RequiresApi
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import dev.openstream.subtitles.JobStore
import dev.openstream.subtitles.SubtitleJob
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val FOLDER = "Download/OpenStream"
private const val SRT_MIME = "application/x-subrip"

/** `<name>.srt` beside the video, or `<name>.ko.srt` when that is taken; null when both are. */
fun srtName(videoName: String, taken: Set<String>): String? {
    val clean = videoName.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), " ").trim()
    val rawBase = if ('.' in clean) clean.substringBeforeLast('.') else clean
    val base = rawBase.trim().ifEmpty { "subtitles" }
    return listOf("$base.srt", "$base.ko.srt").firstOrNull { it !in taken }
}

/** Puts finished subtitles where players find them: next to the video, as a file of their own. */
class SubtitleFiles(private val context: Context, private val jobs: JobStore) {
    private val resolver get() = context.contentResolver

    /**
     * Writes the SRT next to a video this app downloaded and returns its URI; null for any other video. A job that
     * was published before has its file written over, so translating again does not leave a second one.
     */
    suspend fun publish(job: SubtitleJob, srt: String): String? = withContext(Dispatchers.IO) {
        job.srtUri?.let { if (overwrite(Uri.parse(it), srt)) return@withContext it }
        val video = Uri.parse(job.uri)
        if (video.scheme == "file") return@withContext publishBeside(File(video.path ?: return@withContext null), srt)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || video.authority != MediaStore.AUTHORITY) return@withContext null
        val (name, folder) = runCatching { row(video) }.getOrNull() ?: return@withContext null
        if (folder != FOLDER && !folder.startsWith("$FOLDER/")) return@withContext null
        val srtName = srtName(name, namesIn(folder)) ?: return@withContext null
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, srtName)
            put(MediaStore.MediaColumns.MIME_TYPE, SRT_MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
        try {
            resolver.openOutputStream(uri)!!.use { it.write(srt.toByteArray()) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        uri.toString()
    }

    /** Before Android 10 downloads are files in the app's own folder; the SRT goes beside them there. */
    private fun publishBeside(video: File, srt: String): String? {
        val dir = context.getExternalFilesDir("download") ?: return null
        if (video.parentFile?.canonicalPath != dir.canonicalPath) return null
        val name = srtName(video.name, dir.list().orEmpty().toSet()) ?: return null
        val target = File(dir, name)
        writeFileAtomically(target, srt)
        return Uri.fromFile(target).toString()
    }

    private fun overwrite(uri: Uri, srt: String): Boolean = runCatching {
        if (uri.scheme == "file") {
            val file = File(uri.path!!).also { check(it.exists()) }
            writeFileAtomically(file, srt)
        } else {
            resolver.openOutputStream(uri, "wt")!!.use { it.write(srt.toByteArray()) }
        }
    }.isSuccess

    private fun writeFileAtomically(target: File, text: String) {
        val part = File(target.parentFile, "${target.name}.part")
        try {
            part.writeText(text)
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    /** Display name and folder of a MediaStore row. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun row(uri: Uri): Pair<String, String>? =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0).orEmpty() to it.getString(1).orEmpty() else null
        }

    /** The names this app can see in a Downloads folder. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun namesIn(folder: String): Set<String> = resolver.query(
        MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
        "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(folder), null,
    )?.use { buildSet { while (it.moveToNext()) add(it.getString(0).orEmpty()) } }.orEmpty()

    /** Saves the finished SRT into a folder the user picked, usually the one the video is in. */
    suspend fun saveToFolder(job: SubtitleJob, tree: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching { writeToTree(job, tree) }.getOrDefault(false)
    }

    private fun writeToTree(job: SubtitleJob, tree: Uri): Boolean {
        val srt = File(jobs.dir(job.uri), "ko.srt").takeIf { it.exists() }?.readBytes() ?: return false
        val treeId = DocumentsContract.getTreeDocumentId(tree)
        val taken = resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
        )?.use { buildSet { while (it.moveToNext()) add(it.getString(0).orEmpty()) } }.orEmpty()
        val name = srtName(videoName(job), taken) ?: return false
        val doc = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, treeId), SRT_MIME, name) ?: return false
        try {
            resolver.openOutputStream(doc, "wt")!!.use { it.write(srt) }
        } catch (e: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, doc) }
            throw e
        }
        return true
    }

    private fun videoName(job: SubtitleJob): String = runCatching {
        resolver.query(Uri.parse(job.uri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "${job.title.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), " ").trim().ifEmpty { "video" }}.mp4"

    /** Deletes the SRT this app published for the job, if any. */
    fun forget(job: SubtitleJob) {
        val uri = job.srtUri?.let(Uri::parse) ?: return
        runCatching { if (uri.scheme == "file") File(uri.path!!).delete() else resolver.delete(uri, null, null) }
    }

    /**
     * Whether the app can still open [uri] later, with the app closed: a file of its own, a MediaStore row it made,
     * or a document it holds a lasting grant for. Otherwise the audio is taken out as soon as the video is queued.
     */
    fun lastingAccess(uri: Uri): Boolean = when {
        uri.scheme == "file" -> true
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission } -> true
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.authority == MediaStore.AUTHORITY -> runCatching {
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null)?.use {
                it.moveToFirst() && it.getString(0) == context.packageName
            } ?: false
        }.getOrDefault(false)
        else -> false
    }
}
