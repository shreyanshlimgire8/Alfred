package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WavEncoderTest {
    private fun le32(b: ByteArray, at: Int) =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)

    @Test
    fun headerDescribesMono16BitAudio() {
        val wav = WavEncoder.encode(listOf(FloatArray(100), FloatArray(60)), 16_000)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals("data", String(wav, 36, 4))
        assertEquals(16_000, le32(wav, 24))
        assertEquals(320, le32(wav, 40))
        assertEquals(44 + 320, wav.size)
        assertEquals(36 + 320, le32(wav, 4))
    }

    @Test
    fun samplesAreLittleEndianAndClamped() {
        val wav = WavEncoder.encode(listOf(floatArrayOf(1f, -1f, 0.5f, 2f)), 16_000)
        fun s(i: Int) = ((wav[44 + 2 * i + 1].toInt() shl 8) or (wav[44 + 2 * i].toInt() and 0xFF)).toShort().toInt()
        assertEquals(32767, s(0))
        assertEquals(-32767, s(1))
        assertEquals(16383, s(2))
        assertEquals(32767, s(3))
    }

    @Test
    fun longAudioKeepsTheNewestPart() {
        val old = FloatArray(16_000) { 0.1f }
        val recent = FloatArray(16_000) { 0.9f }
        val wav = WavEncoder.encode(listOf(old, recent), 16_000, maxSeconds = 1)
        assertEquals(32_000, le32(wav, 40))
        val first = ((wav[45].toInt() shl 8) or (wav[44].toInt() and 0xFF)).toShort().toInt()
        assertTrue(first > 25_000)
    }

    @Test
    fun base64RoundTrips() {
        assertEquals("AQID", WavEncoder.base64(byteArrayOf(1, 2, 3)))
    }
}
