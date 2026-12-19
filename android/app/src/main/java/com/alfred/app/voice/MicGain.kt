package com.alfred.app.voice

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Automatic gain for the microphone.
 *
 * A phone's recognition microphone has no volume control of its own, and normal speech from arm's length
 * arrives far quieter than the speech the wake word and recognition models were trained on, so only a raised
 * voice is reliably heard. This lifts what is heard to a steady level. Two limits keep it from doing harm:
 * the gain never lifts the room's background noise above [NOISE_LIMIT], and loud sound turns it down at once
 * (and is soft-limited, never clipped hard).
 *
 * Feed it the microphone in order, one block at a time, from one thread.
 */
class MicGain(startGain: Float = 6f) {
    /** The gain at the end of the last block. */
    @Volatile var gain = startGain
        private set

    /** Background noise level (RMS), learnt from the quietest blocks. */
    var noiseFloor = 0.001f
        private set

    /** Recent speech loudness: jumps up with a loud block and fades over a second or two. */
    private var level = 0f

    /** Scales [x] in place ([seconds] long) and returns its loudness (RMS) before scaling. */
    fun process(x: FloatArray, seconds: Float): Float {
        if (x.isEmpty()) return 0f
        val raw = rms(x)
        // Down quickly, up only slowly, so speech does not raise the noise floor.
        noiseFloor = if (raw < noiseFloor) noiseFloor * 0.6f + raw * 0.4f else noiseFloor * (1f + 0.04f * seconds)
        noiseFloor = noiseFloor.coerceIn(MIN_NOISE, MAX_NOISE)
        level = max(raw, level * 0.5f.pow(seconds / 1.2f))

        val wanted = (TARGET_RMS / max(level, 1e-5f)).coerceIn(1f, MAX_GAIN)
        val noiseCap = max(1f, NOISE_LIMIT / noiseFloor)
        val target = min(wanted, noiseCap)
        val before = gain
        // Down at once, so loud speech is never boosted; up gradually, so the level does not pump between words.
        val after = if (target < before) target else before + (target - before) * (1f - exp(-seconds / 0.3f))
        gain = after
        if (before <= 1.01f && after <= 1.01f) return raw
        val step = (after - before) / x.size
        for (i in x.indices) x[i] = tanh(x[i] * (before + step * i))
        return raw
    }

    companion object {
        /** The loudness speech is brought to. */
        const val TARGET_RMS = 0.05f
        const val MAX_GAIN = 30f

        /** Background noise is never lifted above this loudness. */
        const val NOISE_LIMIT = 0.01f
        private const val MIN_NOISE = 0.00005f
        private const val MAX_NOISE = 0.03f

        fun rms(x: FloatArray): Float {
            var sum = 0.0
            for (v in x) sum += v * v
            return sqrt(sum / x.size.coerceAtLeast(1)).toFloat()
        }
    }
}
