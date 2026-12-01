package dev.openstream.subtitles

import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFilesTest {
    @Test fun partialFileIsMissing() {
        val dir = createTempDirectory().toFile()
        val f = ModelFile("a.onnx", "http://x/a", 10)
        File(dir, "a.onnx").writeBytes(ByteArray(4))
        assertEquals(listOf(f), ModelFiles(dir, listOf(f)).missing())
        File(dir, "a.onnx").writeBytes(ByteArray(10))
        assertTrue(ModelFiles(dir, listOf(f)).missing().isEmpty())
    }

    @Test fun knowsTheRealSizes() {
        assertEquals(161_016_054L, ModelFiles(createTempDirectory().toFile()).totalBytes)
    }
}
