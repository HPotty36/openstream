package dev.openstream.subtitles

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A file the speech engine needs, where it comes from and its exact size, which is how it is checked. */
data class ModelFile(val name: String, val url: String, val bytes: Long)

private const val REAZON = "https://huggingface.co/reazon-research/reazonspeech-k2-v2/resolve/main"

/** ReazonSpeech k2 v2 (int8) and Silero VAD. */
val REAZONSPEECH = listOf(
    ModelFile("encoder-epoch-99-avg-1.int8.onnx", "$REAZON/encoder-epoch-99-avg-1.int8.onnx", 154_670_139),
    ModelFile("decoder-epoch-99-avg-1.int8.onnx", "$REAZON/decoder-epoch-99-avg-1.int8.onnx", 2_959_337),
    ModelFile("joiner-epoch-99-avg-1.int8.onnx", "$REAZON/joiner-epoch-99-avg-1.int8.onnx", 2_696_970),
    ModelFile("tokens.txt", "$REAZON/tokens.txt", 45_754),
    ModelFile("silero_vad.onnx", "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx", 643_854),
)

/** The model files in [dir]: which are there, and fetching the rest. */
class ModelFiles(val dir: File, val files: List<ModelFile> = REAZONSPEECH) {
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
                val connection = URI(model.url).toURL().openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 30_000
                connection.readTimeout = 60_000
                if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")
                try {
                    val code = connection.responseCode
                    if (code == 200 && have > 0) { part.delete(); have = 0 }
                    else if (code != 200 && code != 206) throw IOException("HTTP $code")
                    connection.inputStream.use { input ->
                        java.io.FileOutputStream(part, have > 0).use { out ->
                            val buffer = ByteArray(1 shl 16)
                            while (true) {
                                ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                have += n
                                progress(((done + have).toFloat() / total).coerceAtMost(1f))
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
            }
            if (part.length() != model.bytes || !part.renameTo(target)) throw IOException("${model.name}: wrong size")
            done += model.bytes
        }
        progress(1f)
    }
}
