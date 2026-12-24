package com.alfred.app.access

import com.alfred.app.voice.EchoFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskCommandTest {
    @Test
    fun readsScheduledAndChatTasks() {
        assertEquals(
            TaskCommand.Schedule("2026-12-25", "0:00", "send hi to Raj"),
            TaskCommand.parse("Schedule at 2026-12-25 0:00: send hi to Raj"),
        )
        assertEquals(TaskCommand.Chat("Raj", "be funny"), TaskCommand.parse("Auto chat with Raj: be funny"))
        assertEquals(TaskCommand.StopChat, TaskCommand.parse("Stop auto chat"))
        assertNull(TaskCommand.parse("Open YouTube and play a song"))
    }

    @Test
    fun tellsTheOwnerFromAnEcho() {
        val spoken = "The weather in Pune is sunny today."
        assertFalse(EchoFilter.isUser("the weather in Pune is sunny", spoken))
        assertTrue(EchoFilter.isUser("stop", spoken))
        assertTrue(EchoFilter.isUser("what about tomorrow", spoken))
        assertEquals("what about tomorrow", EchoFilter.withoutEcho("weather in Pune what about tomorrow", spoken))
    }
}
