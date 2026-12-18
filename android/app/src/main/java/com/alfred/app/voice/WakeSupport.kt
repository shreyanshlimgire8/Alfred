package com.alfred.app.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/** Wake word sensitivity, stored beside the other wake word preferences. */
class WakeTuning(context: Context) {
    private val prefs = context.getSharedPreferences("alfred_wake", Context.MODE_PRIVATE)

    /** 0 (rarely triggers) to 1 (triggers easily). */
    var sensitivity: Float
        get() = prefs.getFloat("sensitivity2", 0.8f).coerceIn(0f, 1f)
        set(value) = prefs.edit().putFloat("sensitivity2", value.coerceIn(0f, 1f)).apply()

    /** The keyword spotter's threshold: lower hears the phrase more easily. 0.8 gives about 0.074. */
    val threshold: Float get() = 0.25f - 0.22f * sensitivity
}

/**
 * Ways of saying the wake phrase learned from the user's own voice: the pieces the model actually hears
 * when the user says it. Stored in the wake word model's folder, so they go when the model is deleted.
 */
object WakeLearned {
    private const val FILE = "learned_keywords.txt"

    fun readFrom(dir: File): List<String> =
        runCatching { File(dir, FILE).readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())

    private fun dir(context: Context) = ModelManager(context).dir(WakeModels.KWS)

    fun read(context: Context): List<String> = readFrom(dir(context))

    /** Adds [lines] to what is already learned (at most 12 are kept). */
    fun save(context: Context, lines: List<String>) {
        val d = dir(context)
        val merged = (readFrom(d) + lines).distinct().take(12)
        File(d, FILE).writeText(merged.joinToString("\n") + "\n")
    }

    fun clear(context: Context) {
        File(dir(context), FILE).delete()
    }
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

/**
 * Learns how the model hears the user's voice. The wake word model is also a speech recognizer, so it can
 * write down the pieces it hears for a recording. Those pieces, from a few recordings, become extra keywords
 * that match this voice and accent by construction.
 */
class WakeEnroller(private val context: Context) {
    /** Records [seconds] of the microphone and returns the pieces the model heard (empty if nothing). */
    suspend fun listen(seconds: Float, onLevel: (Float) -> Unit): List<String> = withContext(Dispatchers.Default) {
        val models = ModelManager(context)
        check(models.isInstalled(WakeModels.KWS)) { "Download the wake word model first." }
        val dir = models.dir(WakeModels.KWS)
        fun path(name: String) = File(dir, name).absolutePath
        val recognizer = OnlineRecognizer(
            null,
            OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = path("encoder.int8.onnx"),
                        decoder = path("decoder.int8.onnx"),
                        joiner = path("joiner.int8.onnx"),
                    ),
                    tokens = path("tokens.txt"),
                    numThreads = 1,
                ),
                enableEndpoint = false,
                decodingMethod = "greedy_search",
            ),
        )
        try {
            val stream = recognizer.createStream()
            var samples = 0L
            val limit = (seconds * SAMPLE_RATE).toLong()
            MicCapture().capture(chunkSamples = SAMPLE_RATE / 10) { chunk ->
                samples += chunk.size
                var peak = 0f
                for (v in chunk) peak = max(peak, abs(v))
                onLevel(peak)
                stream.acceptWaveform(chunk, SAMPLE_RATE)
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                samples < limit
            }
            stream.acceptWaveform(FloatArray(SAMPLE_RATE / 2), SAMPLE_RATE)
            stream.inputFinished()
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            val pieces = recognizer.getResult(stream).tokens
                .map { it.replace(' ', '\u2581') }
                .filter { it.isNotBlank() }
            stream.release()
            pieces
        } finally {
            recognizer.release()
        }
    }

    companion object {
        /** The words the pieces spell, for showing to the user. */
        fun readable(pieces: List<String>): String = pieces.joinToString("").replace('\u2581', ' ').trim()
    }
}
