package com.alfred.app.voice

import java.util.Base64

/** Packs microphone audio into a mono 16-bit WAV file, which is what the speech-to-text service takes. */
object WavEncoder {
    /** [chunks] are samples in -1..1. Audio beyond [maxSeconds] is dropped from the start (the newest is kept). */
    fun encode(chunks: List<FloatArray>, sampleRate: Int, maxSeconds: Int = 60): ByteArray {
        val maxSamples = sampleRate * maxSeconds
        var total = 0L
        for (c in chunks) total += c.size
        var skip = if (total > maxSamples) (total - maxSamples).toInt() else 0
        val count = (total - skip).toInt()
        val data = ByteArray(count * 2)
        var pos = 0
        for (c in chunks) {
            for (s in c) {
                if (skip > 0) {
                    skip--
                    continue
                }
                val v = (s.coerceIn(-1f, 1f) * 32767f).toInt()
                data[pos++] = (v and 0xFF).toByte()
                data[pos++] = ((v shr 8) and 0xFF).toByte()
            }
        }
        val out = ByteArray(44 + data.size)
        fun put32(at: Int, v: Int) {
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = ((v shr 8) and 0xFF).toByte()
            out[at + 2] = ((v shr 16) and 0xFF).toByte()
            out[at + 3] = ((v shr 24) and 0xFF).toByte()
        }
        fun put16(at: Int, v: Int) {
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = ((v shr 8) and 0xFF).toByte()
        }
        "RIFF".forEachIndexed { i, ch -> out[i] = ch.code.toByte() }
        put32(4, 36 + data.size)
        "WAVEfmt ".forEachIndexed { i, ch -> out[8 + i] = ch.code.toByte() }
        put32(16, 16)
        put16(20, 1) // PCM
        put16(22, 1) // mono
        put32(24, sampleRate)
        put32(28, sampleRate * 2)
        put16(32, 2)
        put16(34, 16)
        "data".forEachIndexed { i, ch -> out[36 + i] = ch.code.toByte() }
        put32(40, data.size)
        System.arraycopy(data, 0, out, 44, data.size)
        return out
    }

    fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
}
