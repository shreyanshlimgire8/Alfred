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

    /** Processor threads for Alfred's voice; the fastest value differs between phones. */
    var ttsThreads: Int
        get() = prefs.getInt("tts_threads", 2).coerceIn(1, 6)
        set(value) = prefs.edit().putInt("tts_threads", value.coerceIn(1, 6)).apply()

    /**
     * Which voice speaks chat replies: "phone" (the phone's own voice, starts at once) or "alfred" (the
     * Kokoro voice chosen in Voice Lab, nicer but slower to start on many phones).
     */
    var chatVoice: String
        get() = prefs.getString("chat_voice_v2", null) ?: "phone"
        set(value) = prefs.edit().putString("chat_voice_v2", value).apply()

    /** The owner's own respellings for names the voice gets wrong, one "name = how it sounds" per line. */
    var pronunciations: String
        get() = prefs.getString("pronunciations", null) ?: ""
        set(value) = prefs.edit().putString("pronunciations", value.take(4000)).apply()
}
