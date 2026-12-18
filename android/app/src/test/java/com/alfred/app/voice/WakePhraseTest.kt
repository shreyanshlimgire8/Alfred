package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseTest {
    private val scores = mapOf(
        "\u2581HE" to -5f, "Y" to -4.5f, "\u2581A" to -3.9f, "L" to -5f, "F" to -5.3f, "RE" to -4.8f, "D" to -4.2f,
        // A competing, worse way to write the same letters must not win.
        "\u2581" to -4.6f, "H" to -6.1f, "E" to -4.2f,
    )

    @Test
    fun cutsThePhraseIntoPieces() {
        assertEquals(
            "\u2581HE Y \u2581A L F RE D :2.0 #0.1 @WAKE",
            WakePhrase.keywordLine("Hey Alfred", scores)!!.lines().first(),
        )
    }

    @Test
    fun extraSpacesAndCaseDoNotMatter() {
        assertEquals(
            WakePhrase.keywordLine("Hey Alfred", scores),
            WakePhrase.keywordLine("  hey   ALFRED ", scores),
        )
    }

    @Test
    fun alfredAlsoGetsSpellingVariants() {
        val lines = WakePhrase.keywordLine("Hey Alfred", scores)!!.lines()
        assertTrue(lines.size > 1)
        assertTrue(lines.all { it.endsWith("@WAKE") })
        assertTrue(WakePhrase.variantPhrases("Hey Alfred").contains("HEY ELFRED"))
    }

    @Test
    fun otherWordsGetNoVariants() {
        assertTrue(WakePhrase.variantPhrases("Hey computer").isEmpty())
    }

    @Test
    fun aWordThatCannotBeWrittenGivesNull() {
        assertNull(WakePhrase.keywordLine("Hey Zorro", scores))
    }

    @Test
    fun readsScoreLines() {
        val parsed = WakePhrase.parseScores(listOf("\u2581THE -3.67910457", "' -4.32136917", "bad"))
        assertEquals(-3.67910457f, parsed["\u2581THE"]!!, 0.0001f)
        assertEquals(-4.32136917f, parsed["'"]!!, 0.0001f)
        assertEquals(2, parsed.size)
    }

    @Test
    fun validatesPhrases() {
        assertTrue(WakePhrase.isValid("Hey Alfred"))
        assertTrue(WakePhrase.isValid("Alfred"))
        assertFalse(WakePhrase.isValid(""))
        assertFalse(WakePhrase.isValid("Hey 4 you"))
        assertFalse(WakePhrase.isValid("one two three four five"))
    }

    @Test
    fun showsLearnedPiecesAsWords() {
        assertEquals("HEY ALFRED", WakeEnroller.readable(listOf("\u2581HE", "Y", "\u2581A", "L", "F", "RE", "D")))
    }
}
