package com.alfred.app.access

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenCallTest {
    @Test
    fun usualWaysOfAskingForASpokenCall() {
        assertEquals(TaskCommand.CallSay("Mom", "Hi Mom"), TaskCommand.parse("Call Mom and tell her: Hi Mom"))
        assertEquals(TaskCommand.CallSay("Mom", "I am late"), TaskCommand.parse("call Mom and tell her I am late"))
        assertEquals(TaskCommand.CallSay("Raj", "I will be late"), TaskCommand.parse("Call and say to Raj: I will be late"))
    }
}
