package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechFixesTest {
    private val list = SetWordList(
        setOf(
            "what's", "what", "is", "the", "time", "Wayne", "Manor", "let", "us", "do", "not", "cannot", "will",
            "app", "moon", "light", "Monday", "it", "hello", "world", "hand", "dog", "dogs", "I", "am", "they", "are",
            "have", "would", "five", "six", "seven",
        ),
    )
    private val pron = SpeechFixes.defaultPronunciations

    private fun fix(s: String) = SpeechFixes.fix(s, list, pron)

    @Test
    fun knownWordsAreLeftAlone() {
        assertEquals("Hello world, it is Monday.", fix("Hello world, it is Monday.").replace("hello", "Hello"))
    }

    @Test
    fun capitalisedContractionIsLowerCased() {
        assertEquals("what's the time", fix("What's the time").lowercase())
        assertTrue(fix("What's the time").startsWith("what's"))
    }

    @Test
    fun curlyApostropheIsHandled() {
        assertEquals("what's", fix("What\u2019s"))
    }

    @Test
    fun possessiveOfAKnownNameKeepsTheName() {
        assertEquals("Wayne Manor", fix("Wayne's Manor"))
        assertEquals("Wayne", fix("Wayne's"))
    }

    @Test
    fun unknownContractionsAreExpanded() {
        assertEquals("they are", fix("They're").lowercase())
        assertEquals("I have", fix("I've"))
        assertEquals("they would", fix("They'd").lowercase())
    }

    @Test
    fun irregularNegatives() {
        assertEquals("cannot", fix("can't"))
        assertEquals("will not", fix("won't"))
        assertEquals("do not", fix("don't"))
        assertEquals("let us", fix("let's"))
    }

    @Test
    fun namesComeFromThePronunciationList() {
        assertEquals("what's app", fix("WhatsApp"))
        assertEquals("Shray ansh", fix("Shreyansh"))
        assertEquals("Shray ansh", fix("Shreyansh's"))
    }

    @Test
    fun unknownCompoundIsSplit() {
        assertEquals("moon light", fix("Moonlight").replace("moon light", "moon light"))
    }

    @Test
    fun unknownWordIsSpelledOutRatherThanDropped() {
        assertEquals("X Q Z", fix("XQZ"))
        assertEquals("Z O R P", fix("Zorp"))
    }

    @Test
    fun punctuationAndNumbersStayPut() {
        assertEquals("what's five, six? seven!", fix("What's 5, 6? 7!"))
    }

    @Test
    fun withoutADictionaryOnlyContractionsAreLowerCased() {
        assertEquals("what's Wayne", SpeechFixes.fix("What's Wayne", null, emptyMap()))
    }

    @Test
    fun customPronunciationsParse() {
        val m = SpeechFixes.parsePronunciations("# note\nSiya = See ya\n bad line \nRaj=Raaj\n")
        assertEquals(mapOf("siya" to "See ya", "raj" to "Raaj"), m)
        assertEquals("See ya", SpeechFixes.fix("Siya", list, m))
    }

    @Test
    fun endingsTheDictionaryLacksFallBackToTheBaseWord() {
        val l = SetWordList(setOf("organize", "move", "quick", "hand", "plan", "story"))
        assertEquals("organize", SpeechFixes.fix("organizing", l, emptyMap()))
        assertEquals("move", SpeechFixes.fix("moved", l, emptyMap()))
        assertEquals("quick", SpeechFixes.fix("quickly", l, emptyMap()))
        assertEquals("plan", SpeechFixes.fix("planning", l, emptyMap()))
        assertEquals("story", SpeechFixes.fix("stories", l, emptyMap()))
    }
}
