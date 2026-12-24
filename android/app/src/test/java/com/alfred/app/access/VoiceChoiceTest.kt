package com.alfred.app.access

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceChoiceTest {
    private val yesNo = listOf("Yes", "No")

    @Test
    fun spokenYesAndNo() {
        assertEquals("Yes", VoiceChoice.match("Yeah, send it.", yesNo)?.option)
        assertEquals("No", VoiceChoice.match("no don't send it", yesNo)?.option)
        assertNull(VoiceChoice.match("what was that", yesNo))
    }

    @Test
    fun cancelAndNames() {
        assertNull(VoiceChoice.match("cancel", yesNo)!!.option)
        val names = listOf("Rahul Sharma", "Rahul Patil")
        assertEquals("Rahul Patil", VoiceChoice.match("Patil", names)?.option)
        assertEquals("Rahul Patil", VoiceChoice.match("the second one", names)?.option)
        assertNull(VoiceChoice.match("Rahul", names))
    }
}
