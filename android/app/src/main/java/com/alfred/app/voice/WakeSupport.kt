package com.alfred.app.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

/** Wake word sensitivity, stored beside the other wake word preferences. */
class WakeTuning(context: Context) {
    private val prefs = context.getSharedPreferences("alfred_wake", Context.MODE_PRIVATE)

    /** 0 (rarely triggers) to 1 (triggers easily). */
    var sensitivity: Float
        get() = prefs.getFloat("sensitivity", 0.75f).coerceIn(0f, 1f)
        set(value) = prefs.edit().putFloat("sensitivity", value.coerceIn(0f, 1f)).apply()

    /** The keyword spotter's threshold: lower hears the phrase more easily. 0.75 gives about 0.085. */
    val threshold: Float get() = 0.25f - 0.22f * sensitivity
}

data class WakeSnapshot(
    val running: Boolean,
    val state: String,
    val heardCount: Int,
    val lastHeardAt: Long,
    val problem: String?,
    val cpuPercent: Float,
)

/** What the wake word service is doing, so Voice Lab can show it. Same process, so plain fields are enough. */
object WakeStatus {
    @Volatile var running = false
    @Volatile var state = "Off"
    @Volatile var heardCount = 0
    @Volatile var lastHeardAt = 0L
    @Volatile var problem: String? = null

    /** Share of one processor core the listening thread has used recently. */
    @Volatile var cpuPercent = 0f

    fun snapshot() = WakeSnapshot(running, state, heardCount, lastHeardAt, problem, cpuPercent)
}

/**
 * Listens for the wake phrase from inside Voice Lab for a few seconds, with a live microphone level, so the
 * wake word can be checked on its own, separately from the background service.
 */
class WakeTest(private val context: Context) {
    suspend fun run(seconds: Int, onLevel: (Float) -> Unit, onHeard: (Int) -> Unit): String =
        withContext(Dispatchers.Default) {
            val models = ModelManager(context)
            check(models.isInstalled(WakeModels.KWS)) { "Download the wake word model first." }
            val settings = WakeSettings(context)
            val line = WakePhrase.keywordLine(
                settings.phrase, WakePhrase.loadScores(context), threshold = WakeTuning(context).threshold,
            ) ?: error("The wake phrase can't be recognised. Use one to four plain words.")
            val engine = WakeWordEngine(models.dir(WakeModels.KWS), line)
            try {
                var heard = 0
                var samples = 0L
                var loudest = 0f
                val limit = seconds.toLong() * SAMPLE_RATE
                MicCapture().capture(chunkSamples = SAMPLE_RATE / 10) { chunk ->
                    samples += chunk.size
                    var peak = 0f
                    for (v in chunk) peak = max(peak, abs(v))
                    loudest = max(loudest, peak)
                    onLevel(peak)
                    if (engine.accept(chunk)) {
                        heard++
                        onHeard(heard)
                    }
                    samples < limit
                }
                "Listened for $seconds seconds. Heard the phrase $heard time(s). Loudest sound %.2f (a normal voice is above 0.05)."
                    .format(loudest)
            } finally {
                engine.release()
            }
        }
}
