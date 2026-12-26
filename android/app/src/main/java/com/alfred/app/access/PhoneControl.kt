package com.alfred.app.access

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import com.alfred.app.ApiException
import com.alfred.app.AuthRepository
import com.alfred.app.ClientHints
import com.alfred.app.SessionStore
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Asks the backend what to do next on the screen. */
class BackendPlanner(
    private val api: AssistApi,
    private val apps: List<String>,
    private val confirmRisky: Boolean = false,
    private val eyes: Eyes? = null,
) : Planner {
    override suspend fun next(goal: String, screen: ScreenView, history: List<String>, step: Int): AgentAction {
        eyes?.act(goal, history)?.let { return it }
        var last: ApiException? = null
        // A dropped connection or a busy model usually works a moment later.
        for (attempt in 1..3) {
            try {
                return parseAction(api.agentStep(goal, screen.text, history, apps, step, confirmRisky))
            } catch (e: ApiException) {
                if (e.code == 401) return AgentAction.Fail("Your sign-in has expired.")
                last = e
                if (attempt < 3) delay(1_500L * attempt)
            }
        }
        val why = last?.message?.take(140) ?: "unknown"
        return AgentAction.Fail(
            if (last?.code == 0) "No connection while working. Check Settings, permissions, in Alfred."
            else "Server error ${last?.code}: $why",
        )
    }

    companion object {
        private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

        /** The server already checked the action; anything unexpected still ends the job rather than guessing. */
        fun parseAction(o: JsonObject): AgentAction = when (o.str("type")) {
            "tap" -> AgentAction.Tap(o.int("id"), o.str("text"))
            "type" -> AgentAction.Type(o.str("text") ?: "", o.int("id"))
            "scroll" -> AgentAction.Scroll(o.str("direction") != "up")
            "long_press" -> o.int("id")?.let { AgentAction.LongPress(it) }
                ?: AgentAction.Fail("I could not work out the next step.")
            "enter" -> AgentAction.Enter
            "ask" -> {
                val options = o["options"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
                if (options.size >= 2) {
                    AgentAction.Ask(o.str("question") ?: "Which one?", options)
                } else {
                    AgentAction.Fail("I could not work out the next step.")
                }
            }
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "wait" -> AgentAction.Wait
            "open_app" -> AgentAction.OpenApp(o.str("app_name") ?: "")
            "done" -> AgentAction.Done(o.str("message") ?: "Done.")
            else -> AgentAction.Fail(o.str("message") ?: "I could not work out the next step.")
        }
    }
}

/** Glue between Alfred's actions and the accessibility service. */
object PhoneControl {
    private const val DONT_ASK = "Yes, don't ask again"

    fun isOn(): Boolean = AlfredAccessibilityService.isRunning()

    /** Does [goal] by operating the screen. [onStatus] gets a short note for each step. */
    suspend fun runTask(context: Context, goal: String, onStatus: (String) -> Unit = {}): AgentResult {
        ClientHints.init(context)
        when (val command = TaskCommand.parse(goal)) {
            is TaskCommand.Schedule -> return Scheduler.schedule(context, command.date, command.time, command.goal)
            is TaskCommand.Chat -> return AutoChat.start(command.contact, command.instructions)
            is TaskCommand.StopChat -> {
                AutoChat.stop()
                return AgentResult(true, "Stopped.", 0)
            }
            is TaskCommand.Remember -> {
                ClientHints.remember(command.fact)
                return AgentResult(true, "Remembered.", 0)
            }
            is TaskCommand.Forget -> {
                return if (ClientHints.forget(command.words) > 0) {
                    AgentResult(true, "Forgotten.", 0)
                } else {
                    AgentResult(false, "I had nothing like that remembered.", 0)
                }
            }
            is TaskCommand.CallSay -> return CallAndSpeak.call(context, command.contact, command.message)
            is TaskCommand.AudioMessage -> return CallAndSpeak.sendAudio(context, command.contact, command.message)
            null -> Unit
        }
        val service = AlfredAccessibilityService.instance
            ?: return AgentResult(false, "Phone control is off. Switch it on in Settings, then ask me again.", 0)
        val store = SessionStore(context)
        val api = AssistApi(store, AuthRepository(store))
        val launcher = AppLauncher(context, service)
        val appNames = launcher.apps().map { it.label }.distinct().sorted().take(300)
        val overlay = ChoiceOverlay(context, service)
        return WorkPill.run(context, "Working\u2026") { say ->
            val planner = LoggingPlanner(
                BackendPlanner(api, appNames, PhoneControlSettings(context).confirmRisky, Eyes(service, api)),
            )
            val agent = PhoneAgent(
                screen = AccessibilityScreen(service, launcher),
                planner = planner,
                onStatus = { note ->
                    say(note)
                    onStatus(note)
                },
                ask = { question, options -> overlay.ask(question, options) },
            )
            var result: AgentResult? = null
            try {
                agent.run(goal).also { result = it }
            } finally {
                val message = result?.message ?: "Cancelled or crashed."
                TaskLog.add(context, goal, result?.success == true, message, planner.steps)
            }
        }
    }

    /**
     * Asks "[question]" when the owner switched on confirmations. True if it may go ahead: confirmations are
     * off, they said yes, or nothing can be shown to ask them.
     */
    suspend fun confirm(context: Context, question: String): Boolean {
        val settings = PhoneControlSettings(context)
        if (!settings.confirmRisky) return true
        val overlay = ChoiceOverlay(context, AlfredAccessibilityService.instance)
        if (!overlay.canShow()) return true
        val answer = overlay.ask(question, listOf("Yes", "No", DONT_ASK))
        if (answer == DONT_ASK) settings.confirmRisky = false
        return answer == "Yes" || answer == DONT_ASK
    }

    /**
     * Waits for WhatsApp's chat to open, presses send once, then checks that the message left the box and reads
     * its tick. True if the message was sent or is on its way.
     */
    suspend fun pressWhatsAppSend(): Boolean {
        val service = AlfredAccessibilityService.instance ?: return false
        val context = service.applicationContext
        val screen = AccessibilityScreen(service, AppLauncher(context, service))
        repeat(12) {
            delay(700)
            val root = service.rootInActiveWindow
            if (root != null && root.packageName?.toString()?.startsWith("com.whatsapp") == true) {
                val node = findSend(root)
                val message = entryText(root)
                if (node != null && screen.click(node) == null) return checkSent(context, service, message)
            }
        }
        TaskLog.add(context, "WhatsApp message", false, "Could not find the send button.", emptyList())
        return false
    }

    private fun entryText(root: AccessibilityNodeInfo): String =
        root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/entry").firstOrNull()?.text?.toString()?.trim().orEmpty()

    private suspend fun checkSent(context: Context, service: AlfredAccessibilityService, message: String): Boolean {
        var left = false
        var tick = ""
        for (i in 0 until 12) {
            delay(700)
            val root = service.rootInActiveWindow ?: continue
            if (root.packageName?.toString()?.startsWith("com.whatsapp") != true) continue
            left = message.isEmpty() || entryText(root) != message
            if (!left) continue
            val last = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/message_text")
                .lastOrNull()?.text?.toString()?.trim()
            // Only trust the tick when the newest bubble is the message just sent.
            if (last != message) continue
            tick = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/status")
                .lastOrNull()?.contentDescription?.toString().orEmpty()
            if (tick.equals("Delivered", true) || tick.equals("Read", true)) break
        }
        val note = when {
            !left -> "Pressed send once, but the message still looks unsent. Check the chat."
            tick.isEmpty() -> "Sent. The tick could not be read."
            else -> "WhatsApp status: $tick"
        }
        TaskLog.add(context, "WhatsApp: ${message.take(60)}", left, note, emptyList())
        return left
    }

    private fun findSend(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send").firstOrNull()?.let { return it }
        return root.findAccessibilityNodeInfosByText("Send").firstOrNull { n ->
            val label = (n.contentDescription ?: n.text)?.toString()?.trim().orEmpty()
            label.equals("Send", ignoreCase = true) && !n.isEditable
        }
    }
}
