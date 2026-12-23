package com.alfred.app.access

import android.content.Context

/** Plain preferences for phone control. */
class PhoneControlSettings(context: Context) {
    private val prefs = context.getSharedPreferences("alfred_phone_control", Context.MODE_PRIVATE)

    /** Ask before calls, texts, WhatsApp messages and risky steps in other apps. Off by default. */
    var confirmRisky: Boolean
        get() = prefs.getBoolean("confirm_risky", false)
        set(value) = prefs.edit().putBoolean("confirm_risky", value).apply()
}
