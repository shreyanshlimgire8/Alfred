package com.alfred.app.access

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAgentTest {
    private class FakeScreen(var views: List<String>, val problem: String? = null) : PhoneScreen {
        var index = 0
        val done = ArrayList<AgentAction>()
        override suspend fun read(): ScreenView {
            val t = views[minOf(index, views.size - 1)]
            return ScreenView(t, t.hashCode())
        }
        override suspend fun perform(action: AgentAction): String? {
            done.add(action)
            index++
            return problem
        }
    }

    private class Script(val actions: List<AgentAction>) : Planner {
        var calls = 0
        val seenHistory = ArrayList<List<String>>()
        override suspend fun next(goal: String, screen: ScreenView, history: List<String>, step: Int): AgentAction {
            seenHistory.add(history)
            return actions[minOf(calls++, actions.size - 1)]
        }
    }

    @Test
    fun runsStepsUntilDone() = runBlocking {
        val screen = FakeScreen(listOf("a", "b", "c"))
        val planner = Script(listOf(AgentAction.OpenApp("Settings"), AgentAction.Tap(2, null), AgentAction.Done("All set")))
        val r = PhoneAgent(screen, planner).run("goal")
        assertTrue(r.success)
        assertEquals("All set", r.message)
        assertEquals(2, screen.done.size)
        assertEquals(listOf("opened the app Settings"), planner.seenHistory[1])
    }

    @Test
    fun failFromThePlannerEndsTheJob() = runBlocking {
        val r = PhoneAgent(FakeScreen(listOf("a")), Script(listOf(AgentAction.Fail("No such app")))).run("g")
        assertFalse(r.success)
        assertEquals("No such app", r.message)
    }

    @Test
    fun stopsWhenStuckOnTheSameStep() = runBlocking {
        val screen = object : PhoneScreen {
            override suspend fun read() = ScreenView("same", 1)
            override suspend fun perform(action: AgentAction): String? = null
        }
        val r = PhoneAgent(screen, Script(listOf(AgentAction.Tap(1, null)))).run("g")
        assertFalse(r.success)
        assertTrue(r.message.contains("stuck"))
    }

    @Test
    fun stopsAtTheStepLimit() = runBlocking {
        val screen = FakeScreen(List(50) { "screen $it" })
        val r = PhoneAgent(screen, Script(listOf(AgentAction.Wait)), maxSteps = 5).run("g")
        assertFalse(r.success)
        assertEquals(5, screen.done.size)
        assertTrue(r.message.contains("too many"))
    }

    @Test
    fun unreadableScreenStopsEarly() = runBlocking {
        val screen = FakeScreen(listOf(""))
        val r = PhoneAgent(screen, Script(listOf(AgentAction.Wait))).run("g")
        assertFalse(r.success)
        assertTrue(r.message.contains("cannot read"))
    }

    @Test
    fun failedStepsAreToldToThePlanner() = runBlocking {
        val screen = FakeScreen(listOf("a", "b", "c"), problem = "no such element")
        val planner = Script(listOf(AgentAction.Tap(9, null), AgentAction.Done("ok")))
        PhoneAgent(screen, planner).run("g")
        assertEquals(listOf("tapped element 9 (failed: no such element)"), planner.seenHistory[1])
    }

    @Test
    fun cancelledJobStops() = runBlocking {
        val r = PhoneAgent(FakeScreen(listOf("a")), Script(listOf(AgentAction.Wait)), stillWanted = { false }).run("g")
        assertFalse(r.success)
        assertEquals("Stopped.", r.message)
    }
}
