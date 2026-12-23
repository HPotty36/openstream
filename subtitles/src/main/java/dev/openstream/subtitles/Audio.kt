@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.openstream.subtitles

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

const val SAMPLE_RATE = 16000

/** Turns interleaved 16-bit sound of any rate and channel count into mono at 16 kHz, piece by piece. */
class MonoResampler(inputRate: Int, private val channels: Int) {
    private val chain: List<AudioProcessor>
    private var inputBuf: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())

    init {
        require(channels > 0) { "channels must be positive: $channels" }
        val processors = mutableListOf<AudioProcessor>()
        if (inputRate != SAMPLE_RATE) {
            val sonic = SonicAudioProcessor()
            sonic.setOutputSampleRateHz(SAMPLE_RATE)
            sonic.configure(AudioProcessor.AudioFormat(inputRate, 1, C.ENCODING_PCM_16BIT))
            processors += sonic
        }
        processors.forEach { it.flush(AudioProcessor.StreamMetadata.DEFAULT) }
        chain = processors
    }

    fun process(pcm: ShortArray): ShortArray {
        val mono = toMono(pcm)
        if (chain.isEmpty()) return mono
        return run(bytesOf(mono), end = false)
    }

    // The channels are averaged; Media3's mixing processor keeps its matrices in an Android-only map.
    private fun toMono(pcm: ShortArray): ShortArray {
        if (channels == 1) return pcm
        return ShortArray(pcm.size / channels) { frame ->
            var sum = 0
            for (c in 0 until channels) sum += pcm[frame * channels + c]
            (sum / channels).toShort()
        }
    }

    /** What is still held back at the end of the sound. */
    fun finish(): ShortArray = if (chain.isEmpty()) ShortArray(0) else run(null, end = true)

    private fun run(input: ByteBuffer?, end: Boolean): ShortArray {
        var data = input ?: ByteBuffer.allocate(0)
        for (processor in chain) {
            val out = java.io.ByteArrayOutputStream()
            while (data.hasRemaining()) {
                val before = data.remaining()
                processor.queueInput(data)
                drain(processor, out)
                check(data.remaining() < before) { "audio processor took no input" }
            }
            if (end) {
                processor.queueEndOfStream()
                while (!processor.isEnded) drain(processor, out)
            }
            drain(processor, out)
            data = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.nativeOrder())
        }
        val shorts = data.order(ByteOrder.nativeOrder()).asShortBuffer()
        return ShortArray(shorts.remaining()).also { shorts.get(it) }
    }

    private fun drain(processor: AudioProcessor, out: java.io.ByteArrayOutputStream) {
        val buffer = processor.output
        if (!buffer.hasRemaining()) return
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        out.write(bytes)
    }

    private fun bytesOf(pcm: ShortArray): ByteBuffer {
        val needed = pcm.size * 2
        if (inputBuf.capacity() < needed) {
            inputBuf = ByteBuffer.allocateDirect(needed).order(ByteOrder.nativeOrder())
        }
        inputBuf.clear()
        inputBuf.limit(needed)
        inputBuf.asShortBuffer().put(pcm)
        return inputBuf
    }
}

/** Writes a video's or a sound file's first audio track as 16-bit little-endian mono at 16 kHz. */
class AudioExtractor(private val context: Context) {
    suspend fun extract(uri: Uri, out: File, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val part = File(out.path + ".part")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: throw IOException("no audio")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            decoder.configure(format, null, null, 0)
            decoder.start()
            out.parentFile?.mkdirs()
            BufferedOutputStream(part.outputStream(), 1 shl 16).use { sink ->
                val info = MediaCodec.BufferInfo()
                var resampler: MonoResampler? = null
                var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
                var inputDone = false
                while (true) {
                    ensureActive()
                    if (!inputDone) {
                        val index = decoder.dequeueInputBuffer(10_000)
                        if (index >= 0) {
                            val size = extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val sampleTime = extractor.sampleTime.coerceAtLeast(0L)
                                decoder.queueInputBuffer(index, 0, size, sampleTime, 0)
                                if (durationUs > 0) progress((sampleTime.toFloat() / durationUs).coerceIn(0f, 1f))
                                extractor.advance()
                            }
                        }
                    }
                    val index = decoder.dequeueOutputBuffer(info, 10_000)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        resampler?.let { write(sink, it.finish()) }
                        val f = decoder.outputFormat
                        pcmEncoding = pcmEncodingOf(f)
                        resampler = MonoResampler(f.getInteger(MediaFormat.KEY_SAMPLE_RATE), f.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    } else if (index >= 0) {
                        if (info.size > 0) {
                            val buffer = decoder.getOutputBuffer(index)!!.order(ByteOrder.nativeOrder())
                            buffer.position(info.offset).limit(info.offset + info.size)
                            val r = resampler ?: decoder.outputFormat.let {
                                pcmEncoding = pcmEncodingOf(it)
                                MonoResampler(it.getInteger(MediaFormat.KEY_SAMPLE_RATE), it.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                            }.also { resampler = it }
                            val pcm = decodePcm16(buffer, info.size, pcmEncoding)
                            write(sink, r.process(pcm))
                        }
                        decoder.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
                resampler?.let { write(sink, it.finish()) }
            }
            if (!part.renameTo(out)) throw IOException("could not keep the audio")
            progress(1f)
        } catch (e: Throwable) {
            part.delete()
            throw e
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun pcmEncodingOf(format: MediaFormat): Int =
        if (Build.VERSION.SDK_INT >= 24 && format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }

    private fun decodePcm16(buffer: ByteBuffer, size: Int, encoding: Int): ShortArray = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> ShortArray(size / 2).also { buffer.asShortBuffer().get(it) }
        AudioFormat.ENCODING_PCM_FLOAT -> {
            val floats = FloatArray(size / 4).also { buffer.asFloatBuffer().get(it) }
            ShortArray(floats.size) { i -> (floats[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).roundToInt().toShort() }
        }
        AudioFormat.ENCODING_PCM_8BIT -> ShortArray(size) { ((buffer.get().toInt() and 0xff) - 128 shl 8).toShort() }
        else -> throw IOException("unsupported PCM encoding: $encoding")
    }

    private fun write(sink: BufferedOutputStream, samples: ShortArray) {
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = samples[i].toInt()
            bytes[2 * i] = s.toByte()
            bytes[2 * i + 1] = (s shr 8).toByte()
        }
        sink.write(bytes)
    }
}
