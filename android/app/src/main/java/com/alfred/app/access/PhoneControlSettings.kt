package com.alfred.app.access

import android.content.Context

/** Plain preferences for phone control. */
class PhoneControlSettings(context: Context) {
    private val prefs = context.getSharedPreferences("alfred_phone_control", Context.MODE_PRIVATE)

    /**
     * Ask before calls, texts, WhatsApp messages and risky steps in other apps. Off by default. The key was
     * renamed so that a choice saved by an earlier version starts again as off.
     */
    var confirmRisky: Boolean
        get() = prefs.getBoolean("confirm_actions", false)
        set(value) = prefs.edit().putBoolean("confirm_actions", value).apply()
}
