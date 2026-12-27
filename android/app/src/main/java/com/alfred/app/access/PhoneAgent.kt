package com.alfred.app.access

import kotlinx.coroutines.withTimeoutOrNull

/** One thing the agent can do on the screen. */
sealed interface AgentAction {
    data class Tap(val id: Int?, val text: String?) : AgentAction
    data class Type(val text: String, val id: Int?) : AgentAction
    data class Scroll(val down: Boolean) : AgentAction
    data class LongPress(val id: Int) : AgentAction
    data object Enter : AgentAction
    data class Ask(val question: String, val options: List<String>) : AgentAction
    data object Back : AgentAction
    data object Home : AgentAction
    data object Wait : AgentAction
    data class OpenApp(val name: String) : AgentAction
    data class Done(val message: String) : AgentAction
    data class Fail(val message: String) : AgentAction

    /** A short description for the step history and the status line. */
    fun describe(): String = when (this) {
        is Tap -> if (id != null) "tapped element $id" else "tapped \"$text\""
        is Type -> "typed \"${text.take(40)}\"" + (id?.let { " into element $it" } ?: "")
        is Scroll -> if (down) "scrolled down" else "scrolled up"
        is LongPress -> "pressed and held element $id"
        Enter -> "pressed enter"
        is Ask -> "asked the owner"
        Back -> "pressed back"
        Home -> "went to the home screen"
        Wait -> "waited"
        is OpenApp -> "opened the app $name"
        is Done -> "finished"
        is Fail -> "gave up"
    }
}

/** The phone's screen as the agent uses it. */
interface PhoneScreen {
    /** Reads what is on screen now. */
    suspend fun read(): ScreenView

    /** Does [action]. Returns null on success, or a short description of what went wrong. */
    suspend fun perform(action: AgentAction): String?
}

/** Decides the next step; in the app this asks the backend. */
interface Planner {
    suspend fun next(goal: String, screen: ScreenView, history: List<String>, step: Int): AgentAction
}

data class AgentResult(val success: Boolean, val message: String, val steps: Int)

/**
 * Runs a multi-step phone job: read the screen, ask the planner for the next step, do it, repeat until the
 * planner says it is done or fails. It never types a message again after submitting it, tries another way once
 * if it gets stuck, and stops if it takes too many steps or too long.
 */
class PhoneAgent(
    private val screen: PhoneScreen,
    private val planner: Planner,
    private val maxSteps: Int = 25,
    private val onStatus: (String) -> Unit = {},
    private val stillWanted: () -> Boolean = { true },
    /** Shows [question] with [options] to the owner and returns the one chosen, or null if cancelled. */
    private val ask: suspend (String, List<String>) -> String? = { _, _ -> null },
) {
    private companion object {
        const val MAX_MILLIS = 4 * 60_000L
        const val MAX_THINKING_MILLIS = 60_000L
    }

    suspend fun run(goal: String): AgentResult {
        val history = ArrayList<String>()
        val submitted = HashSet<String>() // texts typed and then sent or entered
        var typed: String? = null
        var refused = false
        var recovered = false
        var unreadable = 0
        var lastKey = ""
        var repeats = 0
        val seen = HashMap<String, Int>() // the same step on the same screen, however far apart
        val started = System.currentTimeMillis()
        for (step in 0 until maxSteps) {
            if (!stillWanted()) return AgentResult(false, "Stopped.", step)
            if (System.currentTimeMillis() - started > MAX_MILLIS) {
                return AgentResult(false, "That was taking too long, so I stopped.", step)
            }
            val view = screen.read()
            unreadable = if (view.readable) 0 else unreadable + 1
            if (unreadable >= 3) {
                return AgentResult(false, "I cannot read the screen. Is phone control switched on?", step)
            }
            val action = withTimeoutOrNull(MAX_THINKING_MILLIS) { planner.next(goal, view, history.takeLast(20), step) }
                ?: return AgentResult(false, "The AI took too long to answer, so I stopped.", step)
            when (action) {
                is AgentAction.Done -> return AgentResult(true, action.message, step)
                is AgentAction.Fail -> return AgentResult(false, action.message, step)
                is AgentAction.Ask -> {
                    val choice = ask(action.question, action.options)
                        ?: return AgentResult(false, "Cancelled.", step)
                    history.add("asked the owner \"${action.question}\" and they chose \"$choice\"")
                    lastKey = ""
                    repeats = 0
                    continue
                }
                else -> Unit
            }
            if (action is AgentAction.Type && action.text in submitted) {
                if (refused) {
                    return AgentResult(false, "I stopped so it would not be sent twice. Please check the chat.", step)
                }
                refused = true
                history.add(
                    "did NOT type \"${action.text.take(40)}\" again: it was already submitted once. " +
                        "If it shows on screen, say done.",
                )
                continue
            }
            val key = view.fingerprint.toString() + action.toString()
            repeats = if (key == lastKey) repeats + 1 else 0
            lastKey = key
            if (repeats >= 2) {
                if (recovered) {
                    return AgentResult(false, "I got stuck after I ${action.describe()}, so I stopped.", step)
                }
                recovered = true
                seen.remove(key) // the same step in a row is handled here, not as a circle
                history.add("repeating \"${action.describe()}\" changed nothing, so pressed back; try another way")
                screen.perform(AgentAction.Back)
                lastKey = ""
                repeats = 0
                continue
            }

            // Going round in circles: leaving a screen and coming back to redo the same step.
            if (action != AgentAction.Wait && action !is AgentAction.Scroll && action != AgentAction.Back) {
                val times = (seen[key] ?: 0) + 1
                seen[key] = times
                if (times == 3) {
                    history.add(
                        "you already \"${action.describe()}\" twice on this screen, so that part is finished. " +
                            "Do the next part of the goal, or say done.",
                    )
                    continue
                }
                if (times > 3) {
                    return AgentResult(false, "I was going round in circles, so I stopped.", step)
                }
            }

            onStatus(action.describe())
            val problem = screen.perform(action)
            history.add(action.describe() + (if (problem != null) " (failed: $problem)" else ""))
            if (problem == null) {
                if (action is AgentAction.Type) {
                    typed = action.text
                } else if (action is AgentAction.Tap || action == AgentAction.Enter) {
                    typed?.let { submitted.add(it) }
                    typed = null
                }
            }
        }
        return AgentResult(false, "That took too many steps, so I stopped.", maxSteps)
    }
}
