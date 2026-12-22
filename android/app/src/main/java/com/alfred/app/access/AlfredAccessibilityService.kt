package com.alfred.app.access

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * Lets Alfred read the screen and tap, type and scroll, only while a task is running. It does nothing on its
 * own: the work is done by [AccessibilityScreen] when an action asks for it. Turned on by the owner in
 * Android's Accessibility settings.
 */
class AlfredAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile
        var instance: AlfredAccessibilityService? = null
            private set

        fun isRunning(): Boolean = instance != null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Nothing to react to: the screen is read on demand.
    }

    override fun onInterrupt() {
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }
}
