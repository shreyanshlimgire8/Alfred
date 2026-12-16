package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSplitTest {
    @Test
    fun splitsIntoSentences() {
        assertEquals(
            listOf("Good evening, Master Wayne.", "Shall I prepare the car?"),
            AlfredSpeaker.splitForSpeech("Good evening, Master Wayne. Shall I prepare the car?"),
        )
    }

    @Test
    fun veryShortSentencesJoinTheNextOne() {
        assertEquals(listOf("Yes. Of course, sir."), AlfredSpeaker.splitForSpeech("Yes. Of course, sir."))
    }

    @Test
    fun longSentencesAreSplitAtCommas() {
        val long = "First we will look at the weather for the week ahead, then we will go through your calendar " +
            "for tomorrow, and after that we can plan the rest of the evening together, if you like."
        val pieces = AlfredSpeaker.splitForSpeech(long)
        assertTrue(pieces.size >= 2)
        assertTrue(pieces.all { it.length <= 160 })
        assertEquals(long.replace(" ", ""), pieces.joinToString("").replace(" ", ""))
    }

    @Test
    fun piecesWithNothingToSayAreDropped() {
        assertEquals(listOf("Done."), AlfredSpeaker.splitForSpeech("--- Done.").map { it.removePrefix("--- ") })
        assertTrue(AlfredSpeaker.splitForSpeech("*** ...").isEmpty())
    }
}
