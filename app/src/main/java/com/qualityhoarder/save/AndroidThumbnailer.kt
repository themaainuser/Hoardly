package com.qualityhoarder.save

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File

/** A frame at 1 s, scaled to 720 px wide, saved as JPEG at quality 85. Returns null on any failure. */
class AndroidThumbnailer : Thumbnailer {
    override fun make(video: File, out: File): File? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(video.absolutePath)
            val frame = retriever.getFrameAtTime(FRAME_AT_US) ?: retriever.getFrameAtTime() ?: return null
            try {
                val height = maxOf(1, (frame.height.toLong() * WIDTH / maxOf(1, frame.width)).toInt())
                val scaled = Bitmap.createScaledBitmap(frame, WIDTH, height, true)
                try {
                    out.parentFile?.mkdirs()
                    val ok = out.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
                    if (!ok) out.delete()
                    return if (ok) out else null
                } finally {
                    if (scaled !== frame) scaled.recycle()
                }
            } finally {
                frame.recycle()
            }
        } catch (e: Exception) {
            out.delete()
            return null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Nothing to do.
            }
        }
    }

    private companion object {
        const val FRAME_AT_US = 1_000_000L
        const val WIDTH = 720
        const val QUALITY = 85
    }
}
