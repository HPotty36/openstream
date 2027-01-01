package dev.openstream.captions

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import dev.openstream.subtitles.Frames
import dev.openstream.subtitles.Picture
import dev.openstream.subtitles.greyCells
import java.io.ByteArrayOutputStream

// The longer side of a picture sent to be read. Captions are still sharp at this size, and a picture costs by its area.
private const val SIDE = 768
private const val JPEG_QUALITY = 75

/** Stills from a video on the phone, for reading the text shown in them. Throws when the video cannot be opened. */
class VideoFrames(context: Context, uri: Uri) : Frames {
    private val retriever = MediaMetadataRetriever().also {
        try {
            it.setDataSource(context, uri)
        } catch (e: Exception) {
            it.release()
            throw e
        }
    }

    override val durationMs: Long = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L

    override fun at(ms: Long): Picture? {
        val frame = runCatching {
            if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, SIDE, SIDE)
            } else {
                retriever.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let(::fitted)
            }
        }.getOrNull() ?: return null
        try {
            val pixels = IntArray(frame.width * frame.height)
            frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
            val jpeg = ByteArrayOutputStream().also { frame.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
            return Picture(jpeg, greyCells(pixels, frame.width, frame.height))
        } finally {
            frame.recycle()
        }
    }

    private fun fitted(frame: Bitmap): Bitmap {
        val longer = maxOf(frame.width, frame.height)
        if (longer <= SIDE) return frame
        val small = Bitmap.createScaledBitmap(frame, frame.width * SIDE / longer, frame.height * SIDE / longer, true)
        if (small !== frame) frame.recycle()
        return small
    }

    override fun close() {
        runCatching { retriever.release() }
    }
}
