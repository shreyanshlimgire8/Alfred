package com.alfred.app.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** The real phone screen, read and driven through the accessibility service. */
class AccessibilityScreen(
    private val service: AlfredAccessibilityService,
    private val launcher: AppLauncher,
) : PhoneScreen {
    private companion object {
        const val SETTLE_MS = 900L
        const val MAX_ELEMENTS = 250
        const val MAX_DEPTH = 40
    }

    /** The nodes of the last [read], in the same order as the numbers shown to the model. */
    private val nodes = ArrayList<AccessibilityNodeInfo>()
    private val labels = ArrayList<String>()

    override suspend fun read(): ScreenView {
        delay(SETTLE_MS) // let the last action finish drawing
        return withContext(Dispatchers.Default) {
            nodes.clear()
            labels.clear()
            val root = service.rootInActiveWindow
            if (root == null) {
                ScreenView("", 0)
            } else {
                val elements = ArrayList<ScreenElement>()
                collect(root, elements, 0)
                ScreenText.format(elements)
            }
        }
    }

    private fun collect(node: AccessibilityNodeInfo, out: MutableList<ScreenElement>, depth: Int) {
        if (depth > MAX_DEPTH || out.size >= MAX_ELEMENTS) return
        if (!node.isVisibleToUser) return
        val text = when {
            node.isPassword -> "password field"
            else -> node.text?.toString() ?: node.contentDescription?.toString() ?: node.hintText?.toString() ?: ""
        }.trim()
        val editable = node.isEditable
        val scrollable = node.isScrollable
        val clickable = node.isClickable
        if (text.isNotEmpty() || clickable || editable || scrollable) {
            val role = ScreenText.roleOf(node.className?.toString(), editable, node.isCheckable, scrollable)
            out.add(
                ScreenElement(
                    label = text,
                    role = role,
                    clickable = clickable,
                    editable = editable,
                    scrollable = scrollable,
                    checked = if (node.isCheckable) node.isChecked else null,
                    focused = node.isFocused,
                ),
            )
            nodes.add(node)
            labels.add(text)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, out, depth + 1)
        }
    }

    override suspend fun perform(action: AgentAction): String? = when (action) {
        is AgentAction.Tap -> tap(action)
        is AgentAction.Type -> type(action)
        is AgentAction.Scroll -> scroll(action.down)
        is AgentAction.LongPress -> longPress(action.id)
        AgentAction.Enter -> enter()
        AgentAction.Back -> global(AccessibilityService.GLOBAL_ACTION_BACK)
        AgentAction.Home -> global(AccessibilityService.GLOBAL_ACTION_HOME)
        AgentAction.Wait -> {
            delay(1500)
            null
        }
        is AgentAction.OpenApp -> launcher.open(action.name)
        is AgentAction.Done, is AgentAction.Fail, is AgentAction.Ask -> null
    }

    private fun global(code: Int): String? =
        if (service.performGlobalAction(code)) null else "Android would not do that."

    private fun findByText(text: String): AccessibilityNodeInfo? {
        val want = text.trim().lowercase()
        val exact = labels.indexOfFirst { it.lowercase() == want }
        if (exact >= 0) return nodes[exact]
        val partial = labels.indexOfFirst { it.lowercase().contains(want) }
        return if (partial >= 0) nodes[partial] else null
    }

    private suspend fun tap(a: AgentAction.Tap): String? {
        val node = when {
            a.id != null -> nodes.getOrNull(a.id) ?: return "There is no element ${a.id} on this screen."
            a.text != null -> findByText(a.text) ?: return "I could not find \"${a.text}\" on this screen."
            else -> return "Nothing was given to tap."
        }
        return click(node)
    }

    /** Clicks [node], or the nearest clickable thing around it, or taps where it is drawn. */
    suspend fun click(node: AccessibilityNodeInfo): String? {
        var n: AccessibilityNodeInfo? = node
        var hops = 0
        while (n != null && hops < 6) {
            if (n.isClickable && n.isEnabled && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return null
            n = n.parent
            hops++
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return "That element cannot be tapped."
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        return if (gesture(path, 60)) null else "The tap did not work."
    }

    private suspend fun longPress(id: Int): String? {
        val node = nodes.getOrNull(id) ?: return "There is no element $id on this screen."
        var n: AccessibilityNodeInfo? = node
        var hops = 0
        while (n != null && hops < 6) {
            if (n.isLongClickable && n.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return null
            n = n.parent
            hops++
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return "That element cannot be pressed."
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        return if (gesture(path, 900)) null else "The long press did not work."
    }

    /** Presses the keyboard's enter, search or send key in the focused text box. */
    private fun enter(): String? {
        val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: nodes.firstOrNull { it.isFocused && it.isEditable }
            ?: return "No text box is focused."
        if (Build.VERSION.SDK_INT >= 30 &&
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        ) {
            return null
        }
        return "The enter key did not work here. Tap the send or search button instead."
    }

    private suspend fun type(a: AgentAction.Type): String? {
        val node = when {
            a.id != null -> nodes.getOrNull(a.id) ?: return "There is no element ${a.id} on this screen."
            else -> service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: nodes.firstOrNull { it.isEditable }
                ?: return "There is no text box to type in."
        }
        if (node.isPassword) return "I do not type into password fields."
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, a.text)
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) null else "Typing did not work there."
    }

    private suspend fun scroll(down: Boolean): String? {
        val target = nodes.firstOrNull { it.isScrollable }
        if (target != null) {
            val code = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (target.performAction(code)) return null
        }
        val m = service.resources.displayMetrics
        val x = m.widthPixels / 2f
        val from = m.heightPixels * (if (down) 0.7f else 0.3f)
        val to = m.heightPixels * (if (down) 0.3f else 0.7f)
        val path = Path().apply {
            moveTo(x, from)
            lineTo(x, to)
        }
        return if (gesture(path, 300)) null else "I could not scroll."
    }

    private suspend fun gesture(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        val accepted = service.dispatchGesture(
            description,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null,
        )
        if (!accepted && cont.isActive) cont.resume(false)
    }
}
