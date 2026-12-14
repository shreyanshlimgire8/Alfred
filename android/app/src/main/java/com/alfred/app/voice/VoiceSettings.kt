package com.alfred.app.voice

import android.content.Context

/** Plain (non-secret) voice preferences. */
class VoiceSettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("alfred_voice", Context.MODE_PRIVATE)

    /** Kokoro speaker id. 26 is bm_george, a British male voice. */
    var voiceSid: Int
        get() = prefs.getInt("voice_sid", 26)
        set(value) = prefs.edit().putInt("voice_sid", value).apply()

    var speed: Float
        get() = prefs.getFloat("speed", 1.0f)
        set(value) = prefs.edit().putFloat("speed", value).apply()
}
