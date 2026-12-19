package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeStripTest {
    private val phrase = "Hey Alfred"

    @Test
    fun removesThePhraseAtTheStart() {
        assertEquals("WHAT TIME IS IT", WakeStrip.strip("HEY ALFRED WHAT TIME IS IT", phrase))
    }

    @Test
    fun toleratesTheNameBeingMisheard() {
        assertEquals("what's the weather", WakeStrip.strip("hey afraid what's the weather", phrase))
        assertEquals("set a timer", WakeStrip.strip("hey alfried set a timer", phrase))
    }

    @Test
    fun toleratesTheNameSplitInTwo() {
        assertEquals("SET A TIMER", WakeStrip.strip("HEY AL FRED SET A TIMER", phrase))
    }

    @Test
    fun onlyThePhraseLeavesNothing() {
        assertEquals("", WakeStrip.strip("HEY ALFRED", phrase))
        assertEquals("", WakeStrip.strip("hey", phrase))
    }

    @Test
    fun otherSpeechIsLeftAlone() {
        assertEquals("WHAT TIME IS IT", WakeStrip.strip("WHAT TIME IS IT", phrase))
        assertEquals("A timer for ten minutes", WakeStrip.strip("A timer for ten minutes", phrase))
    }

    @Test
    fun doesNotEatTheWordsAfterTheName() {
        assertEquals("THEY CLOSED", WakeStrip.strip("HEY ALFRED THEY CLOSED", phrase))
    }

    @Test
    fun similarWordsAreNotTooLoose() {
        assertTrue(WakeStrip.similar("ALFRED", "AFRAID"))
        assertFalse(WakeStrip.similar("ALFRED", "FRED"))
        assertFalse(WakeStrip.similar("ALFRED", "OFFERED"))
    }

    @Test
    fun aSingleWordPhraseWorks() {
        assertEquals("what time is it", WakeStrip.strip("alfred what time is it", "Alfred"))
    }
}
