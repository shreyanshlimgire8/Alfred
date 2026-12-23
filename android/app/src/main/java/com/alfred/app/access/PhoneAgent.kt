package com.alfred.app.access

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
 * planner says it is done or fails. Stops by itself if it is stuck or takes too many steps.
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
    suspend fun run(goal: String): AgentResult {
        val history = ArrayList<String>()
        var unreadable = 0
        var lastKey = ""
        var repeats = 0
        for (step in 0 until maxSteps) {
            if (!stillWanted()) return AgentResult(false, "Stopped.", step)
            val view = screen.read()
            unreadable = if (view.readable) 0 else unreadable + 1
            if (unreadable >= 3) {
                return AgentResult(false, "I cannot read the screen. Is phone control switched on?", step)
            }
            val action = planner.next(goal, view, history.takeLast(20), step)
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
            val key = view.fingerprint.toString() + action.toString()
            repeats = if (key == lastKey) repeats + 1 else 0
            lastKey = key
            if (repeats >= 2) return AgentResult(false, "I seem to be stuck, so I stopped.", step)

            onStatus(action.describe())
            val problem = screen.perform(action)
            history.add(action.describe() + (if (problem != null) " (failed: $problem)" else ""))
        }
        return AgentResult(false, "That took too many steps, so I stopped.", maxSteps)
    }
}
