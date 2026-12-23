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
 * A reply is spoken while it is still being written: the caller [begin]s an utterance, [feed]s pieces of
 * text as they arrive and [end]s it. Kokoro can be slower than real time on a phone, so (design adapted from
 * the Jarvis project, see THIRD_PARTY_NOTICES.md):
 * - speech is made on one thread and played on another, so the next piece is made while this one plays;
 * - the first piece is very short, so speech starts as early as possible;
 * - later pieces are sized to how fast this phone has been making speech ([SpeechPacer]);
 * - playback waits for a head start of audio ([preBufferMs]) so it does not stop after every comma or full stop;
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
        private const val FIRST_PIECE = 14
        private const val MAX_PIECE = 150
        private const val IDLE_UNLOAD_MS = 600_000L
        private const val MAX_PREBUFFER_WAIT_MS = 3_500L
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
    private val endAudio = FloatArray(0)
    private val endText = String(charArrayOf('\u0000'))

    @Volatile private var voiceSpeed = VoiceSpeed()
    @Volatile private var engine: SpeechSynthesizer? = null
    @Volatile private var loadedThreads = 0
    @Volatile private var player: PcmPlayer? = null
    @Volatile private var current: Utterance? = null
    private var unloadTask: ScheduledFuture<*>? = null // used on the maker thread only

    private class Utterance(val gen: Int) {
        val texts = LinkedBlockingQueue<String>()
        val audio = LinkedBlockingQueue<FloatArray>()
        @Volatile var madeAudio = false
        @Volatile var finished = false
    }

    /** True when the Kokoro voice is downloaded, so chat can use it instead of the phone's own voice. */
    fun isAvailable(): Boolean = models.isInstalled(VoiceModels.TTS)

    /** True while the current utterance has not finished playing (or been stopped). */
    fun isBusy(): Boolean = current?.let { !it.finished } ?: false

    /** Loads the voice in the background so the first reply does not wait for it. */
    fun warmUp() {
        if (!isAvailable()) return
        maker.execute {
            runCatching { ensureEngine() }
            scheduleUnload()
        }
    }

    /**
     * Starts a new utterance, replacing anything being said. Returns false if the voice is not downloaded.
     * [onFailure] is called (from a background thread) if nothing could be spoken.
     */
    fun begin(onFailure: () -> Unit): Boolean {
        if (!isAvailable()) return false
        val gen = generation.incrementAndGet()
        player?.stopNow()
        val utterance = Utterance(gen)
        current = utterance
        playerThread.execute { play(utterance) }
        maker.execute { make(utterance, onFailure) }
        return true
    }

    /** Adds text to speak to the current utterance. */
    fun feed(piece: String) {
        current?.texts?.add(piece)
    }

    /** No more text is coming for the current utterance. */
    fun end() {
        current?.texts?.add(endText)
    }

    fun speak(text: String, onFailure: () -> Unit): Boolean {
        if (!begin(onFailure)) return false
        feed(text)
        end()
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
        SpeechFixes.loadWordList(java.io.File(models.dir(spec), "lexicon-gb-en.txt"))
        engine = created
        loadedThreads = threads
        voiceSpeed = VoiceSpeed() // measured speed belongs to the thread count it was measured with
        return created
    }

    /** Runs on the maker thread: makes each piece of text as it arrives and queues the audio for the player. */
    private fun make(u: Utterance, onFailure: () -> Unit) {
        unloadTask?.cancel(false)
        try {
            if (u.gen != generation.get()) return
            val tts = ensureEngine()
            val sid = settings.voiceSid
            val speakingSpeed = settings.speed
            SpeechFixes.setCustom(settings.pronunciations)
            val pacer = SpeechPacer(voiceSpeed, FIRST_PIECE, MAX_PIECE)
            pacer.startPlaying() // audio goes to the player the moment it is made
            CrashReporter.breadcrumb(app, "Chat voice: speaking")

            while (u.gen == generation.get()) {
                val piece = u.texts.poll(50, TimeUnit.MILLISECONDS) ?: continue
                if (piece === endText) break
                makePaced(
                    piece, pacer, KOKORO_RATE,
                    out = { samples ->
                        if (u.gen != generation.get()) {
                            false
                        } else {
                            u.madeAudio = true
                            u.audio.add(samples)
                            true
                        }
                    },
                    make = { part, emit ->
                        // Every word must be spoken: respell what the voice would otherwise skip.
                        tts.synthesize(SpeechFixes.fix(part), sid, speakingSpeed) { chunk -> emit(chunk) }
                    },
                )
            }
        } catch (e: Throwable) {
            Log.w("AlfredSpeaker", "Making speech failed", e)
            if (!u.madeAudio && u.gen == generation.get()) onFailure()
        } finally {
            u.audio.add(endAudio)
            CrashReporter.clearBreadcrumb(app)
            scheduleUnload()
        }
    }

    /**
     * How much speech to have ready before playing starts. A voice that makes speech slower than it plays
     * would otherwise stop after every sentence or comma while the next piece is made; a bigger head start
     * makes those pauses rarer, at the cost of a slightly later start.
     */
    private fun preBufferMs(): Long {
        val rtf = voiceSpeed.realTimeFactor
        return when {
            rtf <= 0f -> 1_500L // not measured yet on this phone
            rtf < 0.6f -> 300L
            else -> (800 + (rtf - 0.6f) * 2_500).toLong().coerceAtMost(3_500L)
        }
    }

    /** Runs on the player thread: plays what the maker queues, until the end or until replaced. */
    private fun play(u: Utterance) {
        var pcm: PcmPlayer? = null
        var frames = 0L
        val pending = ArrayList<FloatArray>()
        var pendingMs = 0L
        var firstAt = 0L
        var started = false

        fun write(chunk: FloatArray) {
            val p = pcm ?: PcmPlayer(KOKORO_RATE).also {
                pcm = it
                player = it
            }
            if (frames == 0L) ReplyTiming.sound()
            p.write(chunk)
            frames += chunk.size
        }

        fun startNow() {
            started = true
            pending.forEach { write(it) }
            pending.clear()
        }

        try {
            while (true) {
                if (u.gen != generation.get()) {
                    pcm?.stopNow()
                    break
                }
                val chunk = u.audio.poll(50, TimeUnit.MILLISECONDS)
                if (chunk == null) {
                    if (!started && pending.isNotEmpty() && SystemClock.elapsedRealtime() - firstAt > MAX_PREBUFFER_WAIT_MS) {
                        startNow()
                    }
                    continue
                }
                if (chunk === endAudio) {
                    startNow() // the reply is complete: play whatever is left
                    if (frames > 0) pcm?.finish(frames)
                    break
                }
                if (started) {
                    write(chunk)
                    continue
                }
                if (pending.isEmpty()) firstAt = SystemClock.elapsedRealtime()
                pending.add(chunk)
                pendingMs += chunk.size * 1000L / KOKORO_RATE
                if (pendingMs >= preBufferMs()) startNow()
            }
        } catch (e: Throwable) {
            Log.w("AlfredSpeaker", "Playing speech failed", e)
        } finally {
            pcm?.release()
            if (player === pcm) player = null
            u.finished = true
        }
    }
}
