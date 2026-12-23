package dev.openstream.subtitles

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFilesTest {
    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun withServer(handler: (com.sun.net.httpserver.HttpExchange) -> Unit, block: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/file", handler)
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}/file")
        } finally {
            server.stop(0)
        }
    }

    @Test fun partialFileIsMissing() {
        val dir = createTempDirectory().toFile()
        val f = ModelFile("a.onnx", "http://x/a", 10)
        File(dir, "a.onnx").writeBytes(ByteArray(4))
        assertEquals(listOf(f), ModelFiles(dir, listOf(f)).missing())
        File(dir, "a.onnx").writeBytes(ByteArray(10))
        assertTrue(ModelFiles(dir, listOf(f)).missing().isEmpty())
    }

    @Test fun knowsTheRealSizes() {
        assertEquals(287_651_249L, ModelFiles(createTempDirectory().toFile()).totalBytes)
    }

    @Test fun rejectsSha256Mismatch() {
        val payload = "tampered-model".toByteArray()
        withServer({ ex ->
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }) { url ->
            val dir = createTempDirectory().toFile()
            val files = ModelFiles(dir, listOf(ModelFile("m.onnx", url, payload.size.toLong(), sha256 = "0".repeat(64))))
            assertThrows(IOException::class.java) { runBlocking { files.download {} } }
            assertFalse(File(dir, "m.onnx").exists())
            assertFalse(File(dir, "m.onnx.part").exists())
        }
    }

    @Test fun retriesFromZeroOnContentRangeMismatch() {
        val payload = "0123456789".toByteArray()
        var calls = 0
        withServer({ ex ->
            calls++
            val range = ex.requestHeaders.getFirst("Range")
            if (range != null) {
                ex.responseHeaders.add("Content-Range", "bytes 0-9/10")
                ex.sendResponseHeaders(206, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            } else {
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
        }) { url ->
            val dir = createTempDirectory().toFile()
            File(dir, "m.onnx.part").writeBytes("0123".toByteArray())
            val files = ModelFiles(dir, listOf(ModelFile("m.onnx", url, payload.size.toLong(), sha256 = sha256(payload))))
            runBlocking { files.download {} }
            assertEquals(2, calls)
            assertArrayEquals(payload, File(dir, "m.onnx").readBytes())
        }
    }

    @Test fun rejectsOversizedStream() {
        val payload = ByteArray(20) { 1 }
        withServer({ ex ->
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }) { url ->
            val dir = createTempDirectory().toFile()
            val files = ModelFiles(dir, listOf(ModelFile("m.onnx", url, 10L)))
            assertThrows(IOException::class.java) { runBlocking { files.download {} } }
            assertFalse(File(dir, "m.onnx").exists())
            assertFalse(File(dir, "m.onnx.part").exists())
        }
    }
}
