package com.alfred.app

import com.alfred.app.InstantCommands.Command
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstantCommandsTest {
    @Test
    fun severalSimpleCommandsAtOnce() {
        assertEquals(
            listOf(Command.Torch(true), Command.Alarm(19, 0)),
            InstantCommands.parse("Turn on the torch and set an alarm for 7 pm."),
        )
        assertEquals(listOf(Command.Timer(120)), InstantCommands.parse("set a timer for 2 minutes"))
        assertEquals(listOf(Command.Open("youtube")), InstantCommands.parse("YouTube kholo"))
    }

    @Test
    fun anythingUnclearGoesToTheAi() {
        assertNull(InstantCommands.parse("turn on dark mode and play a video"))
        assertNull(InstantCommands.parse("set an alarm for 7"))
        assertNull(InstantCommands.parse("torch on and tell Raj I'm late"))
    }

    @Test
    fun messageReminders() {
        assertEquals("mum" to "ask about Sunday", Watch.reminder("When Mum messages, remind me to ask about Sunday."))
        assertNull(Watch.reminder("Mum likes Sunday"))
    }
}
