package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechStreamCutterTest {
    @Test
    fun firstPieceIsCutEarlyAtAComma() {
        val c = SpeechStreamCutter()
        val pieces = c.add("Good evening, Master Wayne. Shall I prepare the car? ") + c.flush()
        assertEquals(listOf("Good evening,", "Master Wayne.", "Shall I prepare the car?"), pieces)
    }

    @Test
    fun wordByWordArrivalStartsSpeechAtTheFirstComma() {
        val c = SpeechStreamCutter()
        val spoken = ArrayList<String>()
        for (token in listOf("Good", " evening", ",", " Master", " Wayne", ".", " Shall")) {
            spoken += c.add(token)
            if (token == " Master") assertEquals(listOf("Good evening,"), spoken)
        }
        assertEquals(listOf("Good evening,", "Master Wayne."), spoken)
        assertEquals(listOf("Shall"), c.flush())
    }

    @Test
    fun decimalsAreNotSentenceEnds() {
        assertEquals(listOf("It is 0.5 degrees."), SpeechStreamCutter().add("It is 0.5 degrees. "))
    }

    @Test
    fun whatIsLeftComesOutOnFlush() {
        val c = SpeechStreamCutter()
        assertTrue(c.add("Hello there").isEmpty())
        assertEquals(listOf("Hello there"), c.flush())
    }

    @Test
    fun markdownIsNotSpoken() {
        val c = SpeechStreamCutter()
        assertEquals(listOf("Done."), c.add("**Done.** Next"))
        assertEquals(listOf("Next"), c.flush())
    }

    @Test
    fun aLongRunWithoutPunctuationIsStillCut() {
        val c = SpeechStreamCutter()
        val pieces = c.add("word ".repeat(60)) + c.flush()
        assertTrue(pieces.size >= 2)
        assertTrue(pieces.all { it.length <= 160 })
    }

    @Test
    fun aListItemEndsAtTheLineBreak() {
        val c = SpeechStreamCutter()
        assertEquals(listOf("Buy some milk"), c.add("- Buy some milk\nThen eggs"))
        assertEquals(listOf("Then eggs"), c.flush())
    }
}
