package dev.openstream.subtitles

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A file the speech engine needs, where it comes from and its exact size and optional SHA-256 checksum. */
data class ModelFile(val name: String, val url: String, val bytes: Long, val sha256: String? = null)

private const val KANARIA_URL = "https://huggingface.co/Parakeet-Inc/kanaria/resolve/v1.0/onnx/v1_0"

/**
 * Kanaria v1.0 (encoder in int8) and Silero VAD. Kanaria took over from ReazonSpeech k2 v2: on a baseball
 * highlight reel it heard about a sixth more of what was said, at the same speed.
 */
val KANARIA = listOf(
    ModelFile("encoder.q8.onnx", "$KANARIA_URL/encoder.q8.onnx", 264_416_316, "462b7554baad4a64ec9272cfe5126904c296c5be7e6ca6ada9aa4709d33af115"),
    ModelFile("decoder.onnx", "$KANARIA_URL/decoder.onnx", 11_796_276, "c707b1ec5a984187731492ffe7fdcf71d07c3100d00994df95407dd0814b456b"),
    ModelFile("joiner.onnx", "$KANARIA_URL/joiner.onnx", 10_748_942, "d5adbd7cc44de800307c89b55dfc3f6aa7888b071c553e367618c563d5f9071e"),
    ModelFile("tokens.txt", "$KANARIA_URL/tokens.txt", 45_861, "591d1ef10411dda0bda1d01c3d7f17d3e6b9bdf4127b617186fae724fd1ba254"),
    ModelFile("silero_vad.onnx", "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx", 643_854, "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"),
)

/** The model files in [dir]: which are there, and fetching the rest. */
class ModelFiles(val dir: File, val files: List<ModelFile> = KANARIA) {
    val totalBytes: Long = files.sumOf { it.bytes }

    /** Absent, or not the size it should be (a download that was cut off). */
    fun missing(): List<ModelFile> = files.filter { File(dir, it.name).length() != it.bytes }

    fun installedBytes(): Long = files.sumOf { File(dir, it.name).takeIf { f -> f.length() == it.bytes }?.length() ?: 0L }

    fun delete() {
        dir.deleteRecursively()
    }

    fun file(name: String) = File(dir, name)

    /** Fetches what is missing, going on from where an earlier attempt stopped. */
    suspend fun download(progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val todo = missing()
        val total = todo.sumOf { it.bytes }.coerceAtLeast(1)
        var done = 0L
        for (model in todo) {
            val target = File(dir, model.name)
            val part = File(dir, model.name + ".part")
            if (target.exists()) target.delete()
            if (part.length() > model.bytes) part.delete()
            var have = part.length()
            if (have < model.bytes) {
                fetchFile(model, part, have) { now ->
                    progress(((done + now).toFloat() / total).coerceAtMost(1f))
                }
            }
            if (part.length() != model.bytes) {
                part.delete()
                throw IOException("${model.name}: wrong size")
            }
            val expected = model.sha256
            if (expected != null && !sha256Of(part).equals(expected, ignoreCase = true)) {
                part.delete()
                throw IOException("${model.name}: checksum mismatch")
            }
            if (!part.renameTo(target)) throw IOException("${model.name}: could not finish file")
            done += model.bytes
        }
        progress(1f)
    }

    private suspend fun fetchFile(model: ModelFile, part: File, initialHave: Long, onHave: (Long) -> Unit) {
        var have = initialHave
        var attempt = 0
        while (attempt < 2) {
            attempt++
            val connection = URI(model.url).toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")
            try {
                val code = connection.responseCode
                if (code == 200 && have > 0) {
                    part.delete()
                    have = 0
                } else if (code == 206 && have > 0) {
                    val range = connection.getHeaderField("Content-Range").orEmpty().trim()
                    if (!range.startsWith("bytes $have-", ignoreCase = true)) {
                        part.delete()
                        have = 0
                        if (attempt == 1) continue
                        throw IOException("${model.name}: unexpected Content-Range")
                    }
                } else if (code != 200 && code != 206) {
                    throw IOException("HTTP $code")
                }
                connection.inputStream.use { input ->
                    java.io.FileOutputStream(part, have > 0).use { out ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (have + n > model.bytes) {
                                out.close()
                                part.delete()
                                throw IOException("${model.name}: too large")
                            }
                            out.write(buffer, 0, n)
                            have += n
                            onHave(have)
                        }
                    }
                }
                return
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
