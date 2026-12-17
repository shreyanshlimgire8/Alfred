package com.alfred.app.voice

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.alfred.app.CrashReporter
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Speaks chat replies with the Kokoro voice chosen in Voice Lab. One instance for the whole app.
 *
 * Kokoro can be slower than real time on a phone, so the design (adapted from the Jarvis project, see
 * THIRD_PARTY_NOTICES.md) is:
 * - speech is made on one thread and played on another, so the next piece is made while this one plays;
 * - the first piece is short (at most [FIRST_PIECE] characters, cut at a comma), so speech starts early;
 * - later pieces are sized to how fast this phone has been making speech ([SpeechPacer]);
 * - playback is held back just long enough that the rest can be made before the speech runs dry, up to
 *   [HOLD_CAP_SECONDS], so a reply does not stop and start mid-sentence;
 * - the model stays loaded between replies and is freed after [IDLE_UNLOAD_MS] without speech.
 */
class AlfredSpeaker private constructor(private val app: Context) {
    companion object {
        @Volatile private var instance: AlfredSpeaker? = null

        fun get(context: Context): AlfredSpeaker =
            instance ?: synchronized(this) {
                instance ?: AlfredSpeaker(context.applicationContext).also { instance = it }
            }

        private const val KOKORO_RATE = 24_000
        private const val FIRST_PIECE = 40
        private const val MAX_PIECE = 150
        private const val HOLD_CAP_SECONDS = 6.0
        private const val IDLE_UNLOAD_MS = 600_000L
    }

    private val models by lazy { ModelManager(app) }
    private val settings = VoiceSettingsRepository(app)
    private val maker = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "alfred-voice").apply { priority = Thread.MAX_PRIORITY }
    }
    private val playerThread = Executors.newSingleThreadExecutor { r ->
        Thread(r, "alfred-voice-player").apply { priority = Thread.MAX_PRIORITY }
    }
    private val generation = AtomicInteger(0)
    private val end = FloatArray(0)

    @Volatile private var speed = VoiceSpeed()
    @Volatile private var engine: SpeechSynthesizer? = null
    @Volatile private var loadedThreads = 0
    @Volatile private var player: PcmPlayer? = null
    private var unloadTask: ScheduledFuture<*>? = null // used on the maker thread only

    private class Utterance(val gen: Int) {
        val audio = LinkedBlockingQueue<FloatArray>()
        @Volatile var madeAudio = false
    }

    /** True when the Kokoro voice is downloaded, so chat can use it instead of the phone's own voice. */
    fun isAvailable(): Boolean = models.isInstalled(VoiceModels.TTS)

    /** Loads the voice in the background so the first reply does not wait for it. */
    fun warmUp() {
        if (!isAvailable()) return
        maker.execute {
            runCatching { ensureEngine() }
            scheduleUnload()
        }
    }

    /**
     * Starts speaking [text], replacing anything already being said. Returns false if the voice is not
     * downloaded; [onFailure] is called (from a background thread) if nothing could be spoken.
     */
    fun speak(text: String, onFailure: () -> Unit): Boolean {
        if (!isAvailable()) return false
        val gen = generation.incrementAndGet()
        player?.stopNow()
        val utterance = Utterance(gen)
        playerThread.execute { play(utterance) }
        maker.execute { make(utterance, text, onFailure) }
        return true
    }

    fun stop() {
        generation.incrementAndGet()
        player?.stopNow()
    }

    /** Frees the voice model's memory. It reloads on the next reply. */
    fun release() {
        stop()
        maker.execute {
            unloadTask?.cancel(false)
            engine?.release()
            engine = null
        }
    }

    private fun scheduleUnload() {
        unloadTask?.cancel(false)
        unloadTask = maker.schedule({
            engine?.release()
            engine = null
        }, IDLE_UNLOAD_MS, TimeUnit.MILLISECONDS)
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
        speed = VoiceSpeed() // measured speed belongs to the thread count it was measured with
        return created
    }

    /** Runs on the maker thread: makes the speech piece by piece and queues it for the player. */
    private fun make(u: Utterance, text: String, onFailure: () -> Unit) {
        unloadTask?.cancel(false)
        try {
            if (u.gen != generation.get()) return
            val tts = ensureEngine()
            val sid = settings.voiceSid
            val voiceSpeed = settings.speed
            val pacer = SpeechPacer(speed, FIRST_PIECE, MAX_PIECE)
            CrashReporter.breadcrumb(app, "Chat voice: speaking")

            val start = SystemClock.elapsedRealtime()
            val estimatedSeconds = text.length / 14.0 / voiceSpeed
            val pending = ArrayList<FloatArray>()
            var released = false
            var madeMs = 0L

            fun releasePending() {
                pending.forEach { u.audio.add(it) }
                pending.clear()
                released = true
                pacer.startPlaying()
            }

            makePaced(
                text, pacer, KOKORO_RATE,
                out = { samples ->
                    if (u.gen != generation.get()) {
                        false
                    } else {
                        u.madeAudio = true
                        if (released) {
                            u.audio.add(samples)
                        } else {
                            // Hold playback until enough is made that the rest can be made before it runs out.
                            pending.add(samples)
                            madeMs += samples.size * 1000L / KOKORO_RATE
                            val workMs = SystemClock.elapsedRealtime() - start
                            val factor = workMs.toDouble() / madeMs
                            val needed = if (factor > 1.0) {
                                minOf(estimatedSeconds * (1.0 - 1.0 / factor) * 1.15, HOLD_CAP_SECONDS)
                            } else {
                                0.0
                            }
                            if (madeMs / 1000.0 >= needed) releasePending()
                        }
                        true
                    }
                },
                make = { piece, emit -> tts.synthesize(piece, sid, voiceSpeed) { chunk -> emit(chunk) } },
            )
            if (!released && u.gen == generation.get()) releasePending()
        } catch (e: Throwable) {
            Log.w("AlfredSpeaker", "Making speech failed", e)
            if (!u.madeAudio && u.gen == generation.get()) onFailure()
        } finally {
            u.audio.add(end)
            CrashReporter.clearBreadcrumb(app)
            scheduleUnload()
        }
    }

    /** Runs on the player thread: plays what the maker queues, until the end or until replaced. */
    private fun play(u: Utterance) {
        var pcm: PcmPlayer? = null
        var frames = 0L
        try {
            while (true) {
                if (u.gen != generation.get()) {
                    pcm?.stopNow()
                    break
                }
                val chunk = u.audio.poll(50, TimeUnit.MILLISECONDS) ?: continue
                if (chunk === end) {
                    if (frames > 0) pcm?.finish(frames)
                    break
                }
                val p = pcm ?: PcmPlayer(KOKORO_RATE).also {
                    pcm = it
                    player = it
                }
                p.write(chunk)
                frames += chunk.size
            }
        } catch (e: Throwable) {
            Log.w("AlfredSpeaker", "Playing speech failed", e)
        } finally {
            pcm?.release()
            if (player === pcm) player = null
        }
    }
}
