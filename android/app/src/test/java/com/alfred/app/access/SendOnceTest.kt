package com.alfred.app.access

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SendOnceTest {
    @Test
    fun aMessageIsNotTypedAgainAfterItWasSent() = runBlocking {
        var screens = 0
        val done = ArrayList<AgentAction>()
        val screen = object : PhoneScreen {
            override suspend fun read() = ScreenView("screen ${screens++}", screens)
            override suspend fun perform(action: AgentAction): String? {
                done.add(action)
                return null
            }
        }
        val actions = listOf(AgentAction.Type("hi", 1), AgentAction.Tap(2, null), AgentAction.Type("hi", 1))
        var calls = 0
        val planner = object : Planner {
            override suspend fun next(goal: String, screen: ScreenView, history: List<String>, step: Int): AgentAction =
                actions[minOf(calls++, actions.size - 1)]
        }
        val result = PhoneAgent(screen, planner).run("send hi")
        assertFalse(result.success)
        assertTrue(result.message.contains("twice"))
        assertEquals(2, done.size)
    }
}
