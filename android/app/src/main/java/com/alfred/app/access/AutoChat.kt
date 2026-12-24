package com.alfred.app.access

import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import com.alfred.app.ApiException
import com.alfred.app.AuthRepository
import com.alfred.app.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps a WhatsApp chat going for the owner: waits for the other person, writes a reply in the owner's style
 * and sends it. It only ever types in the chat it started in, shows a Stop pill the whole time, hands back to
 * the owner for anything serious, and ends after [MAX_MINUTES] minutes.
 */
object AutoChat {
    private const val MAX_MINUTES = 30
    private const val MAX_REPLIES = 40

    @Volatile private var job: Job? = null
    private var pill: View? = null

    fun stop() {
        job?.cancel()
    }

    fun start(contact: String, instructions: String): AgentResult {
        val service = AlfredAccessibilityService.instance
            ?: return AgentResult(false, "Phone control is off. Switch it on in Voice Lab, then ask me again.", 0)
        stop()
        job = CoroutineScope(Dispatchers.Default).launch {
            var end = "Auto chat ended."
            try {
                val opened = PhoneControl.runTask(
                    service.applicationContext,
                    "In WhatsApp, open the chat named \"$contact\" (use the search if needed). Do not type or send " +
                        "anything. Say done when that chat is open.",
                )
                if (!opened.success) {
                    end = opened.message
                } else {
                    withContext(Dispatchers.Main) { showPill(service, contact) }
                    end = chat(service, contact, instructions)
                }
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    hidePill(service)
                    Toast.makeText(service, end, Toast.LENGTH_LONG).show()
                }
            }
        }
        return AgentResult(true, "Chatting.", 0)
    }

    private fun byId(root: AccessibilityNodeInfo?, id: String): List<AccessibilityNodeInfo> =
        root?.findAccessibilityNodeInfosByViewId("com.whatsapp:id/$id") ?: emptyList()

    private fun title(root: AccessibilityNodeInfo?): String? =
        byId(root, "conversation_contact_name").firstOrNull()?.text?.toString()

    /** The visible messages, oldest first; true marks the owner's own, which sit on the right. */
    private fun read(root: AccessibilityNodeInfo?, width: Int): List<Pair<Boolean, String>> =
        byId(root, "message_text").map { node ->
            val box = Rect()
            node.getBoundsInScreen(box)
            Triple(box.top, width - box.right < box.left, node.text?.toString()?.take(1000).orEmpty())
        }.filter { it.third.isNotBlank() }.sortedBy { it.first }.map { it.second to it.third }

    private suspend fun chat(service: AlfredAccessibilityService, contact: String, instructions: String): String {
        val store = SessionStore(service.applicationContext)
        val api = AssistApi(store, AuthRepository(store))
        val screen = AccessibilityScreen(service, AppLauncher(service.applicationContext, service))
        val width = service.resources.displayMetrics.widthPixels
        val endAt = SystemClock.elapsedRealtime() + MAX_MINUTES * 60_000L
        var header: String? = null
        var answered = ""
        var replies = 0
        var away = 0
        var failures = 0
        while (SystemClock.elapsedRealtime() < endAt && replies < MAX_REPLIES) {
            delay(2_500)
            val root = service.rootInActiveWindow
            val name = title(root)
            if (name == null || (header != null && name != header)) {
                away++
                if (away >= 36) return "Auto chat stopped because the chat was left."
                continue
            }
            header = name
            away = 0
            val lines = read(root, width)
            if (lines.isEmpty() || lines.last().first) continue
            val key = lines.takeLast(3).toString()
            if (key == answered) continue
            delay(2_500) // they may still be typing
            val again = read(service.rootInActiveWindow, width)
            if (again.takeLast(3).toString() != key) continue
            val reply = try {
                api.chatReply(contact, instructions, again.takeLast(20))
            } catch (e: ApiException) {
                failures++
                if (failures >= 3) return "Auto chat stopped: ${e.message}"
                delay(5_000)
                continue
            } ?: return "$contact said something that needs you, so I stopped."
            val now = service.rootInActiveWindow
            if (title(now) != header) continue
            val entry = byId(now, "entry").firstOrNull() ?: continue
            if (!entry.isShowingHintText && !entry.text.isNullOrBlank()) continue // you are typing
            val text = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, reply)
            }
            entry.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text)
            delay(700)
            val send = byId(service.rootInActiveWindow, "send").firstOrNull() ?: continue
            if (screen.click(send) == null) {
                answered = key
                replies++
                failures = 0
            }
        }
        return "Auto chat reached its limit and stopped."
    }

    private fun showPill(service: AlfredAccessibilityService, contact: String) {
        val density = service.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val view = TextView(service).apply {
            text = "Alfred is chatting with $contact  \u00B7  Stop"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xF02F6BFF.toInt(), 0xF08E54FF.toInt()),
            ).apply { cornerRadius = dp(24).toFloat() }
            isClickable = true
            setOnClickListener { stop() }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(90)
        }
        runCatching {
            service.getSystemService(WindowManager::class.java).addView(view, params)
            pill = view
        }
    }

    private fun hidePill(service: AlfredAccessibilityService) {
        pill?.let { runCatching { service.getSystemService(WindowManager::class.java).removeView(it) } }
        pill = null
    }
}
