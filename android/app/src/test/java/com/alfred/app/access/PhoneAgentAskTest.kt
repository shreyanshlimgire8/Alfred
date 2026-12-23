package com.alfred.app.access

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAgentAskTest {
    private class Screen : PhoneScreen {
        var performed = 0
        override suspend fun read(): ScreenView {
            val t = "screen $performed"
            return ScreenView(t, t.hashCode())
        }
        override suspend fun perform(action: AgentAction): String? {
            performed++
            return null
        }
    }

    private class Script(val actions: List<AgentAction>) : Planner {
        var calls = 0
        val histories = ArrayList<List<String>>()
        override suspend fun next(goal: String, screen: ScreenView, history: List<String>, step: Int): AgentAction {
            histories.add(history)
            return actions[minOf(calls++, actions.size - 1)]
        }
    }

    @Test
    fun askingTheOwnerFeedsTheAnswerBackIntoTheHistory() = runBlocking {
        val screen = Screen()
        val planner = Script(
            listOf(AgentAction.Ask("Which Sam?", listOf("Sam A", "Sam B")), AgentAction.Tap(1, null), AgentAction.Done("ok")),
        )
        val asked = ArrayList<String>()
        val r = PhoneAgent(screen, planner, ask = { q, options ->
            asked.add(q + options.joinToString())
            options[1]
        }).run("g")
        assertTrue(r.success)
        assertEquals(listOf("Which Sam?Sam A, Sam B"), asked)
        assertEquals(listOf("asked the owner \"Which Sam?\" and they chose \"Sam B\""), planner.histories[1])
        assertEquals(1, screen.performed)
    }

    @Test
    fun cancellingTheQuestionStopsTheJob() = runBlocking {
        val planner = Script(listOf(AgentAction.Ask("Which?", listOf("a", "b"))))
        val r = PhoneAgent(Screen(), planner, ask = { _, _ -> null }).run("g")
        assertFalse(r.success)
        assertEquals("Cancelled.", r.message)
    }

    @Test
    fun newActionsAreDescribed() {
        assertEquals("pressed enter", AgentAction.Enter.describe())
        assertEquals("pressed and held element 3", AgentAction.LongPress(3).describe())
    }
}
