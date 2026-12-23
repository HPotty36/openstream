package dev.openstream.platform

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody

/** Default maximum size for text/JSON HTTP responses read into memory (10 MiB). */
const val DEFAULT_MAX_BODY_BYTES = 10L shl 20

/** Executes [request] asynchronously and cancels the underlying OkHttp call if the coroutine is cancelled. */
suspend fun OkHttpClient.executeCancellable(request: Request): Response =
    suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response) { _, value, _ -> value.close() }
                    } else {
                        response.close()
                    }
                }
            },
        )
    }

/** Reads a response body as UTF-8 text up to [maxBytes], throwing [IOException] if larger. */
fun ResponseBody.readStringBounded(maxBytes: Long = DEFAULT_MAX_BODY_BYTES): String {
    val length = contentLength()
    if (length > maxBytes) throw IOException("response too large ($length bytes)")
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var total = 0L
    byteStream().use { input ->
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw IOException("response too large")
            out.write(buffer, 0, n)
        }
    }
    return out.toString(Charsets.UTF_8.name())
}
