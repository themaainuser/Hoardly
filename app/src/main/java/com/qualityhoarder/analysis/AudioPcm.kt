package com.qualityhoarder.analysis

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Pure: turns decoded 16-bit PCM into the mono 16 kHz WAV sent to the model. */
object AudioPcm {
    const val TARGET_RATE = 16000

    /** Averages interleaved [channels] into one channel. */
    fun downmix(pcm: ShortArray, channels: Int): ShortArray {
        if (channels <= 0) return ShortArray(0)
        if (channels == 1) return pcm.copyOf()
        val frames = pcm.size / channels
        return ShortArray(frames) { f ->
            var sum = 0
            val base = f * channels
            for (c in 0 until channels) sum += pcm[base + c]
            (sum / channels).toShort()
        }
    }

    /**
     * Averages the channels, resamples linearly from [sampleRate] to 16 kHz, and keeps at most
     * [maxSeconds]. Empty for empty or invalid input.
     */
    fun toMono16k(pcm: ShortArray, channels: Int, sampleRate: Int, maxSeconds: Int): ShortArray {
        if (channels <= 0 || sampleRate <= 0 || maxSeconds <= 0) return ShortArray(0)
        val mono = downmix(pcm, channels)
        if (mono.isEmpty()) return mono
        val full = mono.size.toLong() * TARGET_RATE / sampleRate
        val outLen = minOf(full, maxSeconds.toLong() * TARGET_RATE).toInt()
        if (sampleRate == TARGET_RATE) return mono.copyOf(outLen)
        val step = sampleRate.toDouble() / TARGET_RATE
        val last = mono.size - 1
        return ShortArray(outLen) { j ->
            val src = j * step
            val i0 = minOf(src.toInt(), last)
            val i1 = minOf(i0 + 1, last)
            val frac = src - i0
            Math.round(mono[i0] * (1 - frac) + mono[i1] * frac).toInt().toShort()
        }
    }

    /** A standard 44-byte RIFF/WAVE header (PCM, mono, 16-bit, little-endian) followed by [pcm]. */
    fun wav(pcm: ShortArray, sampleRate: Int = TARGET_RATE): ByteArray {
        val dataLen = pcm.size * 2
        val b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray(Charsets.US_ASCII))
        b.putInt(36 + dataLen)
        b.put("WAVE".toByteArray(Charsets.US_ASCII))
        b.put("fmt ".toByteArray(Charsets.US_ASCII))
        b.putInt(16)                 // fmt chunk size
        b.putShort(1)                // PCM
        b.putShort(1)                // mono
        b.putInt(sampleRate)
        b.putInt(sampleRate * 2)     // byte rate
        b.putShort(2)                // block align
        b.putShort(16)               // bits per sample
        b.put("data".toByteArray(Charsets.US_ASCII))
        b.putInt(dataLen)
        for (s in pcm) b.putShort(s)
        return b.array()
    }
}
