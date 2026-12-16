package com.alfred.app.voice

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.alfred.app.CrashReporter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Speaks chat replies with the Kokoro voice chosen in Voice Lab. One instance for the whole app; the voice
 * model stays loaded between replies because loading takes several seconds.
 *
 * A reply is cut into sentences and made one at a time. Kokoro can be slower than real time on a phone, so
 * playback is held back just long enough that the speech never runs dry (see [run]).
 */
class AlfredSpeaker private constructor(private val app: Context) {
    companion object {
        @Volatile private var instance: AlfredSpeaker? = null

        fun get(context: Context): AlfredSpeaker =
            instance ?: synchronized(this) {
                instance ?: AlfredSpeaker(context.applicationContext).also { instance = it }
            }

        private const val MAX_PIECE = 160
        private const val SHORT_PIECE = 20

        /** Cuts [text] into pieces that are quick to make: sentences, long ones split at commas. */
        fun splitForSpeech(text: String): List<String> {
            val pieces = ArrayList<String>()
            text.replace(Regex("\\s+"), " ").trim().split(Regex("(?<=[.!?])\\s+")).forEach { sentence ->
                var rest = sentence.trim()
                while (rest.length > MAX_PIECE) {
                    val comma = rest.lastIndexOf(',', MAX_PIECE)
                    val space = rest.lastIndexOf(' ', MAX_PIECE)
                    val end = when {
                        comma > 40 -> comma + 1
                        space > 40 -> space
                        else -> MAX_PIECE
                    }
                    pieces.add(rest.substring(0, end).trim())
                    rest = rest.substring(end).trim()
                }
                if (rest.isNotEmpty()) pieces.add(rest)
            }
            val merged = ArrayList<String>()
            pieces.filter { p -> p.any { it.isLetterOrDigit() } }.forEach { p ->
                val last = merged.lastOrNull()
                if (last != null && last.length < SHORT_PIECE && last.length + 1 + p.length <= MAX_PIECE) {
                    merged[merged.size - 1] = "$last $p"
                } else {
                    merged.add(p)
                }
            }
            return merged
        }
    }

    private val models by lazy { ModelManager(app) }
    private val settings = VoiceSettingsRepository(app)
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "alfred-speaker") }
    private val generation = AtomicInteger(0)

    @Volatile private var engine: SpeechSynthesizer? = null
    @Volatile private var loadedThreads = 0
    @Volatile private var player: PcmPlayer? = null

    /** True when the Kokoro voice is downloaded, so chat can use it instead of the phone's own voice. */
    fun isAvailable(): Boolean = models.isInstalled(VoiceModels.TTS)

    /** Loads the voice in the background so the first reply does not wait for it. */
    fun warmUp() {
        if (!isAvailable()) return
        executor.execute { runCatching { ensureEngine() } }
    }

    /**
     * Starts speaking [text], replacing anything already being said. Returns false if the voice is not
     * downloaded; [onFailure] is called (from a background thread) if speaking fails part way.
     */
    fun speak(text: String, onFailure: () -> Unit): Boolean {
        if (!isAvailable()) return false
        val gen = generation.incrementAndGet()
        player?.stopNow()
        executor.execute { run(text, gen, onFailure) }
        return true
    }

    fun stop() {
        generation.incrementAndGet()
        player?.stopNow()
    }

    /** Frees the voice model's memory. It reloads on the next reply. */
    fun release() {
        stop()
        executor.execute {
            engine?.release()
            engine = null
        }
    }

    private fun ensureEngine(): SpeechSynthesizer {
        val threads = settings.ttsThreads
        engine?.let {
            if (loadedThreads == threads) return it
            it.release()
            engine = null
        }
        val spec = VoiceModels.TTS
        check(models.isInstalled(spec)) { "Alfred's voice is not downloaded." }
        CrashReporter.breadcrumb(app, "Chat voice: loading the voice model")
        val created = KokoroSynthesizer(models.dir(spec), threads)
        engine = created
        loadedThreads = threads
        return created
    }

    private fun run(text: String, gen: Int, onFailure: () -> Unit) {
        if (gen != generation.get()) return
        var out: PcmPlayer? = null
        try {
            val tts = ensureEngine()
            val rate = tts.sampleRate
            val pieces = splitForSpeech(text)
            if (pieces.isEmpty()) return
            val pcm = PcmPlayer(rate)
            out = pcm
            player = pcm
            val sid = settings.voiceSid
            val speed = settings.speed

            CrashReporter.breadcrumb(app, "Chat voice: speaking")
            val start = SystemClock.elapsedRealtimeNanos()
            var writeNanos = 0L
            var frames = 0L
            var started = false
            val pending = ArrayList<FloatArray>()
            val estimatedSeconds = text.length / 14.0 / speed

            fun play(chunk: FloatArray) {
                val w = SystemClock.elapsedRealtimeNanos()
                pcm.write(chunk)
                writeNanos += SystemClock.elapsedRealtimeNanos() - w
            }

            fun startPlayback() {
                pending.forEach { play(it) }
                pending.clear()
                started = true
            }

            for (piece in pieces) {
                if (gen != generation.get()) break
                tts.synthesize(piece, sid, speed) { chunk ->
                    if (gen != generation.get()) return@synthesize false
                    frames += chunk.size
                    if (started) {
                        play(chunk)
                    } else {
                        // Hold playback until enough is made that the rest can be made before it runs out.
                        pending.add(chunk)
                        val made = frames.toDouble() / rate
                        val work = (SystemClock.elapsedRealtimeNanos() - start - writeNanos) / 1e9
                        val factor = work / made
                        val needed = if (factor > 1.0) minOf(estimatedSeconds * (1.0 - 1.0 / factor) * 1.15, 8.0) else 0.0
                        if (made >= needed) startPlayback()
                    }
                    true
                }
            }
            if (gen != generation.get()) {
                pcm.stopNow()
                return
            }
            if (!started) startPlayback()
            if (frames > 0) pcm.finish(frames)
        } catch (e: Throwable) {
            Log.w("AlfredSpeaker", "Speaking failed", e)
            if (gen == generation.get()) onFailure()
        } finally {
            out?.release()
            if (player === out) player = null
            CrashReporter.clearBreadcrumb(app)
        }
    }
}
