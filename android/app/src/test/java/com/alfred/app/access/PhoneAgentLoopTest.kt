package com.alfred.app.access

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PhoneAgentLoopTest {
    /** Alternates between two screens and two steps, like reopening settings again and again. */
    @Test
    fun stopsWhenGoingRoundInCircles() = runBlocking {
        val views = ArrayList<ScreenView>()
        var reads = 0
        var done = 0
        val screen = object : PhoneScreen {
            override suspend fun read(): ScreenView {
                if (views.isEmpty()) {
                    views.add(ScreenView("one", 1))
                    views.add(ScreenView("two", 2))
                }
                return views[reads++ % 2]
            }

            override suspend fun perform(action: AgentAction): String? {
                done++
                return null
            }
        }
        val planner = object : Planner {
            override suspend fun next(goal: String, screen: ScreenView, history: List<String>, step: Int): AgentAction =
                if (step % 2 == 0) AgentAction.OpenApp("Settings") else AgentAction.Tap(1, null)
        }
        val result = PhoneAgent(screen, planner).run("turn on dark mode and play a video")
        assertFalse(result.success)
        assertEquals("I was going round in circles, so I stopped.", result.message)
        assertEquals(4, done)
    }
}
