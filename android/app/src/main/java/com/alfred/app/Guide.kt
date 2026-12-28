package com.alfred.app

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.alfred.app.access.AccessibilityScreen
import com.alfred.app.access.AgentAction
import com.alfred.app.access.AlfredAccessibilityService
import com.alfred.app.access.AppLauncher
import com.alfred.app.access.AssistApi
import com.alfred.app.access.BackendPlanner
import com.alfred.app.access.PhoneAgent
import com.alfred.app.access.PhoneScreen
import com.alfred.app.access.ScreenView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Show me how": Alfred works out each step as usual but only points at it, and you do the tapping. Nothing is
 * tapped or typed for you.
 */
object Guide {
    private val REQUEST = Regex("^(?:show me how to|guide me to|teach me (?:how )?to)\\s+(.+?)[.?!]*$", RegexOption.IGNORE_CASE)
    private const val WAIT_MS = 40_000L
    private var job: Job? = null
    private var banner: TextView? = null
    private var ring: View? = null

    /** What to be shown, when [message] asks for it. */
    fun task(message: String): String? = REQUEST.find(message.trim())?.groupValues?.get(1)

    /** The label of element [id] in the screen text, whose lines look like: [3] button "Wi-Fi" (tap). */
    fun labelOf(screen: String, id: Int): String? =
        screen.lineSequence().firstOrNull { it.startsWith("[$id] ") }
            ?.substringAfter('"', "")?.substringBeforeLast('"', "")?.takeIf { it.isNotBlank() }

    fun start(service: AlfredAccessibilityService, task: String) {
        job?.cancel()
        job = CoroutineScope(Dispatchers.Main).launch {
            try {
                ClientHints.init(service)
                say(service, "Working out the steps\u2026")
                val store = SessionStore(service)
                val api = AssistApi(store, AuthRepository(store))
                val launcher = AppLauncher(service, service)
                val real = AccessibilityScreen(service, launcher)
                val names = launcher.apps().map { it.label }.distinct().sorted().take(300)
                var last = ScreenView("", 0)
                var gaveUp = false
                val pointer = object : PhoneScreen {
                    override suspend fun read(): ScreenView = real.read().also { last = it }

                    override suspend fun perform(action: AgentAction): String? {
                        point(service, action, last.text)
                        val before = last.fingerprint
                        var waited = 0L
                        while (waited < WAIT_MS) {
                            delay(600)
                            waited += 1500 // reading the screen takes most of a second too
                            if (real.read().fingerprint != before) {
                                clearRing(service)
                                return null
                            }
                        }
                        gaveUp = true
                        return "The user did not do that step."
                    }
                }
                val result = PhoneAgent(
                    screen = pointer,
                    planner = BackendPlanner(api, names),
                    stillWanted = { !gaveUp },
                ).run(task)
                clearRing(service)
                say(service, if (gaveUp) "Guide stopped." else result.message)
                delay(4000)
            } finally {
                clear(service)
            }
        }
    }

    private fun point(service: AlfredAccessibilityService, action: AgentAction, screen: String) {
        clearRing(service)
        val label = (action as? AgentAction.Tap)?.let { tap -> tap.text ?: tap.id?.let { labelOf(screen, it) } }
        val words = when (action) {
            is AgentAction.Tap -> if (label != null) "Tap \"$label\"" else "Tap the next button"
            is AgentAction.LongPress -> "Press and hold " + (labelOf(screen, action.id) ?: "the item")
            is AgentAction.Type -> "Type \"${action.text.take(60)}\""
            is AgentAction.Scroll -> if (action.down) "Scroll down" else "Scroll up"
            is AgentAction.OpenApp -> "Open ${action.name}"
            AgentAction.Enter -> "Press enter on the keyboard"
            AgentAction.Back -> "Go back"
            AgentAction.Home -> "Go to the home screen"
            else -> "Wait a moment"
        }
        say(service, words)
        val root = service.rootInActiveWindow ?: return
        val node = label?.let { wanted ->
            val found = root.findAccessibilityNodeInfosByText(wanted).filter { it.isVisibleToUser }
            found.firstOrNull { (it.text ?: it.contentDescription)?.toString().equals(wanted, ignoreCase = true) }
                ?: found.firstOrNull()
        } ?: return
        val box = Rect()
        node.getBoundsInScreen(box)
        if (box.isEmpty) return
        val view = View(service).apply {
            background = GradientDrawable().apply {
                cornerRadius = 24f
                setStroke(8, Color.parseColor("#FF6FD3FF"))
            }
        }
        val place = params(box.width() + 24, box.height() + 24, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
            gravity = Gravity.TOP or Gravity.START
            x = box.left - 12
            y = box.top - 12
        }
        runCatching { service.getSystemService(WindowManager::class.java).addView(view, place) }
            .onSuccess { ring = view }
    }

    private fun params(width: Int, height: Int, extra: Int) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or extra,
        PixelFormat.TRANSLUCENT,
    )

    /** The instruction at the bottom of the screen. Tapping it stops the guide. */
    private fun say(service: AlfredAccessibilityService, words: String) {
        banner?.let {
            it.text = "$words\nTap here to stop"
            return
        }
        val view = TextView(service).apply {
            text = "$words\nTap here to stop"
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(40, 28, 40, 28)
            background = GradientDrawable().apply {
                cornerRadius = 40f
                setColor(Color.parseColor("#EE202A44"))
            }
            setOnClickListener {
                job?.cancel()
                clear(service)
            }
        }
        val place = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, 0).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 160
        }
        runCatching { service.getSystemService(WindowManager::class.java).addView(view, place) }
            .onSuccess { banner = view }
    }

    private fun clearRing(service: AlfredAccessibilityService) {
        ring?.let { runCatching { service.getSystemService(WindowManager::class.java).removeView(it) } }
        ring = null
    }

    private fun clear(service: AlfredAccessibilityService) {
        clearRing(service)
        banner?.let { runCatching { service.getSystemService(WindowManager::class.java).removeView(it) } }
        banner = null
    }
}
