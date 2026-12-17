package com.qualityhoarder.analysis

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPcmTest {
    private fun ascii(b: ByteArray, at: Int) = String(b, at, 4, Charsets.US_ASCII)
    private fun le(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

    @Test fun wavWritesTheStandardHeaderAndLittleEndianData() {
        val wav = AudioPcm.wav(shortArrayOf(1, -1, 32767))
        assertEquals(44 + 6, wav.size)
        val b = le(wav)
        assertEquals("RIFF", ascii(wav, 0))
        assertEquals(36 + 6, b.getInt(4))
        assertEquals("WAVE", ascii(wav, 8))
        assertEquals("fmt ", ascii(wav, 12))
        assertEquals(16, b.getInt(16))
        assertEquals(1, b.getShort(20).toInt())        // PCM
        assertEquals(1, b.getShort(22).toInt())        // mono
        assertEquals(16000, b.getInt(24))
        assertEquals(32000, b.getInt(28))              // byte rate
        assertEquals(2, b.getShort(32).toInt())        // block align
        assertEquals(16, b.getShort(34).toInt())       // bits per sample
        assertEquals("data", ascii(wav, 36))
        assertEquals(6, b.getInt(40))
        assertArrayEquals(
            byteArrayOf(0x01, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7F),
            wav.copyOfRange(44, 50),
        )
    }

    @Test fun wavUsesTheGivenSampleRate() {
        val b = le(AudioPcm.wav(ShortArray(0), sampleRate = 8000))
        assertEquals(8000, b.getInt(24))
        assertEquals(16000, b.getInt(28))
        assertEquals(0, b.getInt(40))
    }

    @Test fun stereoIsAveragedToMono() {
        val out = AudioPcm.toMono16k(shortArrayOf(100, 200, -100, -300, 32767, 32767), 2, 16000, 180)
        assertArrayEquals(shortArrayOf(150, -200, 32767), out)
    }

    @Test fun downmixOfMonoIsACopy() {
        val pcm = shortArrayOf(1, 2, 3)
        assertArrayEquals(pcm, AudioPcm.downmix(pcm, 1))
    }

    @Test fun fortyEightKilohertzBecomesOneThirdTheLength() {
        val ramp = ShortArray(48000) { (it % 30000).toShort() }
        val out = AudioPcm.toMono16k(ramp, 1, 48000, 180)
        assertEquals(16000, out.size)
        assertEquals(0, out[0].toInt())
        assertEquals(300, out[100].toInt())          // sample 300 of the ramp
    }

    @Test fun upsamplingInterpolatesLinearly() {
        val out = AudioPcm.toMono16k(shortArrayOf(0, 100), 1, 8000, 180)
        assertEquals(4, out.size)
        assertEquals(0, out[0].toInt())
        assertEquals(50, out[1].toInt())
        assertEquals(100, out[2].toInt())
        assertEquals(100, out[3].toInt())            // held at the last sample
    }

    @Test fun fortyFourKilohertzStereoIsResampledToo() {
        val out = AudioPcm.toMono16k(ShortArray(44100 * 2), 2, 44100, 180)
        assertEquals(16000, out.size)
    }

    @Test fun theResultIsTrimmedAtMaxSeconds() {
        val out = AudioPcm.toMono16k(ShortArray(16000 * 5), 1, 16000, 2)
        assertEquals(32000, out.size)
        val fromStereo48k = AudioPcm.toMono16k(ShortArray(48000 * 2 * 4), 2, 48000, 3)
        assertEquals(48000, fromStereo48k.size)
    }

    @Test fun emptyOrInvalidInputGivesNothing() {
        assertTrue(AudioPcm.toMono16k(ShortArray(0), 2, 44100, 180).isEmpty())
        assertTrue(AudioPcm.toMono16k(shortArrayOf(1, 2), 0, 44100, 180).isEmpty())
        assertTrue(AudioPcm.toMono16k(shortArrayOf(1, 2), 1, 0, 180).isEmpty())
    }
}
