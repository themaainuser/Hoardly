package com.qualityhoarder.analysis

import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Samples a video with Android's media stack (R13r-7). Frames: [FRAME_COUNT] stills spread evenly,
 * scaled down so the longer side is at most [MAX_SIDE] px, as JPEG. Audio: the first audio track
 * decoded to PCM, mixed to mono 16 kHz, at most [MAX_AUDIO_SECONDS], as WAV (null when there is no
 * audio track). A part that can't be read is left out rather than failing the analysis. Everything
 * is released in `finally`. Not unit-tested: it needs a device.
 */
class AndroidMediaSampler : MediaSampler {

    override suspend fun sample(video: File): MediaSample = withContext(Dispatchers.IO) {
        val frames = try {
            frames(video)
        } catch (e: Exception) {
            emptyList()
        }
        val wav = try {
            audio(video) { isActive }
        } catch (e: Exception) {
            null
        }
        MediaSample(frames, wav)
    }

    private fun frames(video: File): List<ByteArray> {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(video.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            if (durationMs == null || durationMs <= 0) return emptyList()
            val out = ArrayList<ByteArray>(FRAME_COUNT)
            for (i in 0 until FRAME_COUNT) {
                val timeUs = ((i + 0.5) / FRAME_COUNT * durationMs * 1000).toLong()
                val frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                out += jpeg(frame)
            }
            return out
        } finally {
            retriever.release()
        }
    }

    private fun jpeg(frame: Bitmap): ByteArray {
        val longer = maxOf(frame.width, frame.height)
        val scaled = if (longer > MAX_SIDE) {
            val f = MAX_SIDE.toFloat() / longer
            Bitmap.createScaledBitmap(
                frame, (frame.width * f).roundToInt().coerceAtLeast(1), (frame.height * f).roundToInt().coerceAtLeast(1), true,
            )
        } else {
            frame
        }
        try {
            val bytes = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bytes)
            return bytes.toByteArray()
        } finally {
            if (scaled !== frame) scaled.recycle()
            frame.recycle()
        }
    }

    private fun audio(video: File, active: () -> Boolean): ByteArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(video.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            return decode(extractor, decoder, format, active)
        } finally {
            try {
                codec?.stop()
            } catch (e: Exception) {
                // Already stopped or broken; release below.
            }
            try {
                codec?.release()
            } catch (e: Exception) {
                // Nothing more to free.
            }
            extractor.release()
        }
    }

    private fun decode(extractor: MediaExtractor, decoder: MediaCodec, input: MediaFormat, active: () -> Boolean): ByteArray? {
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var isFloat = false
        val mono = ShortList()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var idle = 0
        while (active()) {
            if (!inputDone) {
                val inIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                if (inIndex >= 0) {
                    val buffer = decoder.getInputBuffer(inIndex) ?: break
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = decoder.outputFormat
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                outIndex >= 0 -> {
                    idle = 0
                    val out = decoder.getOutputBuffer(outIndex)
                    if (out != null && info.size > 0) {
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        mono.append(AudioPcm.downmix(pcm16(out, isFloat), channels), cap = MAX_AUDIO_SECONDS * rate)
                    }
                    decoder.releaseOutputBuffer(outIndex, false)
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (ended || mono.size >= MAX_AUDIO_SECONDS * rate) break
                }
                // A decoder that never signals the end of the stream.
                inputDone && ++idle > MAX_IDLE_POLLS -> break
            }
        }
        if (mono.size == 0) return null
        val pcm = AudioPcm.toMono16k(mono.toArray(), 1, rate, MAX_AUDIO_SECONDS)
        return if (pcm.isEmpty()) null else AudioPcm.wav(pcm)
    }

    /** One decoder output buffer as 16-bit samples (float output is converted). */
    private fun pcm16(buffer: ByteBuffer, isFloat: Boolean): ShortArray {
        val b = buffer.slice().order(ByteOrder.nativeOrder())
        return if (isFloat) {
            val floats = b.asFloatBuffer()
            ShortArray(floats.remaining()) { (floats.get(it).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
        } else {
            val shorts = b.asShortBuffer()
            ShortArray(shorts.remaining()).also { shorts.get(it) }
        }
    }

    /** A growable sample buffer that never grows past what the time limit needs. */
    private class ShortList {
        private var data = ShortArray(1 shl 16)
        var size = 0
            private set

        fun append(s: ShortArray, cap: Int) {
            val keep = minOf(s.size, maxOf(0, cap - size))
            if (keep == 0) return
            val needed = size + keep
            if (needed > data.size) data = data.copyOf(minOf(maxOf(needed, data.size * 2), maxOf(needed, cap)))
            s.copyInto(data, size, 0, keep)
            size = needed
        }

        fun toArray(): ShortArray = data.copyOf(size)
    }

    companion object {
        const val FRAME_COUNT = 12
        const val MAX_SIDE = 1024
        const val JPEG_QUALITY = 80
        const val MAX_AUDIO_SECONDS = 180
        private const val TIMEOUT_US = 10_000L
        private const val MAX_IDLE_POLLS = 300
    }
}
