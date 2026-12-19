package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class MicGainTest {
    private fun tone(amplitude: Float, samples: Int = 1600) =
        FloatArray(samples) { i -> amplitude * sin(2.0 * PI * 200.0 * i / 16000.0).toFloat() }

    @Test
    fun quietSpeechAfterQuietRoomIsLifted() {
        val gain = MicGain()
        repeat(10) { gain.process(tone(0.0003f), 0.1f) } // a quiet room
        var last = tone(0.01f)
        val input = MicGain.rms(last)
        repeat(10) {
            last = tone(0.01f)
            gain.process(last, 0.1f)
        }
        assertTrue("output ${MicGain.rms(last)} vs input $input", MicGain.rms(last) > input * 3f)
    }

    @Test
    fun loudSoundNeverExceedsFullScale() {
        val gain = MicGain()
        val loud = tone(0.9f)
        gain.process(loud, 0.1f)
        assertTrue(loud.all { abs(it) <= 1f })
    }

    @Test
    fun returnsTheLoudnessBeforeScaling() {
        val block = tone(0.2f)
        val expected = MicGain.rms(block)
        assertEquals(expected, MicGain().process(block, 0.1f), 0.0001f)
    }
}
