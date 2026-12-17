package com.alfred.app.voice

import android.app.Application
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alfred.app.CrashReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/** British male Kokoro v1.0 voices. The ids follow Kokoro's fixed voice order; your ear confirms them. */
data class VoiceOption(val sid: Int, val name: String)

val BRITISH_VOICES = listOf(
    VoiceOption(24, "Daniel"),
    VoiceOption(25, "Fable"),
    VoiceOption(26, "George"),
    VoiceOption(27, "Lewis"),
)

/** The parts that can be checked one at a time, in the order they should be tried. */
enum class Smoke(val key: String, val label: String) {
    VAD("vad", "1. Voice detection"),
    ASR("asr", "2. Speech recognition"),
    TTS("tts", "3. Alfred's voice (no sound)"),
    SPEAKER("speaker", "4. Speaker (a short beep)"),
    MIC("mic", "5. Microphone"),
}

data class TtsResult(val firstAudioMs: Long, val computeMs: Long, val audioSeconds: Float) {
    val realTimeFactor: Float get() = if (audioSeconds > 0f) computeMs / 1000f / audioSeconds else 0f
}

data class LabState(
    val listening: Boolean = false,
    val speechDetected: Boolean = false,
    val partial: String = "",
    val finalText: String = "",
    val asrNote: String = "",
    val ttsText: String = "Good evening, Master Wayne. Shall I prepare the car, or would you prefer a quiet night in?",
    val speed: Float = 1.0f,
    val voiceSid: Int = 26,
    val ttsThreads: Int = 2,
    val playingSid: Int? = null,
    val ttsResults: Map<Int, TtsResult> = emptyMap(),
    val loadNotes: Map<String, String> = emptyMap(),
    val smoke: Map<String, String> = emptyMap(),
    val smokeRunning: String? = null,
    val error: String? = null,
)

/** Backs the Voice Lab screen: model downloads, a hearing test and a voice audition with benchmarks. */
class VoiceLabViewModel(app: Application) : AndroidViewModel(app) {
    val models = ModelManager(app)
    private val settings = VoiceSettingsRepository(app)

    var state by mutableStateOf(
        LabState(voiceSid = settings.voiceSid, speed = settings.speed, ttsThreads = settings.ttsThreads),
    )
        private set

    private val downloads = mutableMapOf<String, Job>()
    private var vad: VoiceActivityDetector? = null
    private var asr: OfflineSpeechRecognizer? = null
    private var tts: SpeechSynthesizer? = null

    @Volatile private var stopListeningRequested = false
    @Volatile private var cancelSpeech = false
    @Volatile private var player: PcmPlayer? = null

    private fun now() = SystemClock.elapsedRealtime()

    private fun note(key: String, text: String) {
        state = state.copy(loadNotes = state.loadNotes + (key to text))
    }

    /** Records the step in progress, so a crash inside the native speech engine can still be diagnosed. */
    private fun step(label: String) = CrashReporter.breadcrumb(getApplication(), label)

    private fun stepDone() = CrashReporter.clearBreadcrumb(getApplication())

    /** The voice used in real chat; freed here so two copies of the voice model are never in memory. */
    private fun releaseChatVoice() = AlfredSpeaker.get(getApplication()).release()

    /** Fails with a clear message instead of letting the native engine crash on a missing file. */
    private fun requireFiles(spec: ModelSpec, vararg names: String) {
        check(models.isInstalled(spec)) { "Download ${spec.title.lowercase()} first." }
        val missing = names.filter { !models.file(spec, it).exists() }
        check(missing.isEmpty()) {
            "${spec.title} is incomplete (missing ${missing.joinToString()}). Delete it and download it again."
        }
    }

    fun setError(message: String?) {
        state = state.copy(error = message)
    }

    // ---- models ----

    fun download(spec: ModelSpec) {
        if (downloads[spec.id]?.isActive == true) return
        state = state.copy(error = null)
        downloads[spec.id] = viewModelScope.launch {
            step("Downloading ${spec.title}")
            try {
                models.install(spec)
            } finally {
                stepDone()
            }
        }
    }

    fun cancelDownload(spec: ModelSpec) {
        downloads[spec.id]?.cancel()
    }

    fun deleteModel(spec: ModelSpec) {
        downloads[spec.id]?.cancel()
        // Engines hold the files open, so release them before deleting.
        when (spec.id) {
            VoiceModels.VAD.id -> { vad?.release(); vad = null }
            VoiceModels.ASR.id -> { asr?.release(); asr = null }
            VoiceModels.TTS.id -> { tts?.release(); tts = null; releaseChatVoice() }
        }
        models.delete(spec)
        state = state.copy(loadNotes = state.loadNotes - spec.id)
    }

    // ---- engines, loaded on first use and timed ----
    // The engines stay loaded between uses: reloading costs several seconds each time.

    private fun releaseListeningEngines() {
        vad?.release(); vad = null
        asr?.release(); asr = null
    }

    private fun releaseVoice() {
        tts?.release(); tts = null
    }

    private fun loadVad(): VoiceActivityDetector {
        vad?.let { return it }
        requireFiles(VoiceModels.VAD, "silero_vad.onnx")
        step("Loading the voice detection model")
        val t = now()
        val engine = SileroVad(models.file(VoiceModels.VAD, "silero_vad.onnx").absolutePath)
        note("vad", "Voice detection loaded in ${now() - t} ms")
        vad = engine
        return engine
    }

    private fun loadAsr(): OfflineSpeechRecognizer {
        asr?.let { return it }
        requireFiles(
            VoiceModels.ASR,
            "encoder-epoch-99-avg-1.int8.onnx", "decoder-epoch-99-avg-1.int8.onnx",
            "joiner-epoch-99-avg-1.int8.onnx", "tokens.txt",
        )
        step("Loading the speech recognition model")
        val t = now()
        val engine = SherpaRecognizer(models.dir(VoiceModels.ASR))
        note("asr", "Speech recognition loaded in ${now() - t} ms")
        asr = engine
        return engine
    }

    private fun loadTts(): SpeechSynthesizer {
        tts?.let { return it }
        requireFiles(
            VoiceModels.TTS,
            "model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-gb-en.txt", "espeak-ng-data", "dict",
        )
        releaseChatVoice()
        step("Loading Alfred's voice model")
        val t = now()
        val engine = KokoroSynthesizer(models.dir(VoiceModels.TTS), state.ttsThreads)
        note("tts", "Voice model loaded in ${now() - t} ms (${state.ttsThreads} threads)")
        tts = engine
        return engine
    }

    /** Changes how many processor threads Alfred's voice uses (here and in chat); it reloads on next use. */
    fun setTtsThreads(threads: Int) {
        if (state.listening || state.playingSid != null || state.smokeRunning != null) return
        releaseVoice()
        settings.ttsThreads = threads
        releaseChatVoice()
        state = state.copy(ttsThreads = threads, ttsResults = emptyMap())
    }

    // ---- crash check: one part at a time ----

    fun runSmokeTest(test: Smoke) {
        if (state.listening || state.playingSid != null || state.smokeRunning != null) {
            state = state.copy(error = "Wait for the current test to finish first.")
            return
        }
        state = state.copy(smokeRunning = test.key, error = null, smoke = state.smoke - test.key)
        viewModelScope.launch(Dispatchers.Default) {
            val startMemory = residentMb()
            val started = now()
            var outcome = "Cancelled."
            try {
                outcome = when (test) {
                    Smoke.VAD -> smokeVad()
                    Smoke.ASR -> smokeAsr()
                    Smoke.TTS -> smokeTts()
                    Smoke.SPEAKER -> smokeSpeaker()
                    Smoke.MIC -> smokeMic()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                outcome = "FAILED: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                stepDone()
                val summary = "$outcome (${now() - started} ms, memory $startMemory to ${residentMb()} MB)"
                state = state.copy(smokeRunning = null, smoke = state.smoke + (test.key to summary))
            }
        }
    }

    // Each check loads its engine on its own and frees it afterwards, so a crash points at one part only.

    private fun smokeVad(): String {
        requireFiles(VoiceModels.VAD, "silero_vad.onnx")
        releaseListeningEngines()
        releaseVoice()
        step("Crash check, voice detection: loading the model")
        val engine = SileroVad(models.file(VoiceModels.VAD, "silero_vad.onnx").absolutePath)
        try {
            step("Crash check, voice detection: analysing 2 seconds of silence")
            val silence = FloatArray(512)
            repeat(SAMPLE_RATE * 2 / 512) { engine.accept(silence) }
            return if (engine.isSpeech) "OK, but silence was mistaken for speech." else "OK. Silence was correctly ignored."
        } finally {
            step("Crash check, voice detection: releasing the model")
            engine.release()
        }
    }

    private fun smokeAsr(): String {
        requireFiles(
            VoiceModels.ASR,
            "encoder-epoch-99-avg-1.int8.onnx", "decoder-epoch-99-avg-1.int8.onnx",
            "joiner-epoch-99-avg-1.int8.onnx", "tokens.txt",
        )
        releaseListeningEngines()
        releaseVoice()
        step("Crash check, speech recognition: loading the model")
        val engine = SherpaRecognizer(models.dir(VoiceModels.ASR))
        try {
            step("Crash check, speech recognition: opening a stream")
            val session = engine.newSession()
            try {
                step("Crash check, speech recognition: decoding 2 seconds of silence")
                val silence = FloatArray(SAMPLE_RATE / 10)
                repeat(20) { session.accept(silence) }
                step("Crash check, speech recognition: finishing the stream")
                val text = session.finish()
                return "OK. Decoded 2 seconds of silence, text heard: \"$text\"."
            } finally {
                session.close()
            }
        } finally {
            step("Crash check, speech recognition: releasing the model")
            engine.release()
        }
    }

    private fun smokeTts(): String {
        requireFiles(
            VoiceModels.TTS,
            "model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-gb-en.txt", "espeak-ng-data", "dict",
        )
        releaseListeningEngines()
        releaseVoice()
        releaseChatVoice()
        step("Crash check, Alfred's voice: loading the model")
        val engine = KokoroSynthesizer(models.dir(VoiceModels.TTS), state.ttsThreads)
        try {
            step("Crash check, Alfred's voice: making a short sentence (nothing is played)")
            var samples = 0L
            engine.synthesize("Good evening.", state.voiceSid, 1.0f) { chunk ->
                samples += chunk.size
                true
            }
            return "OK. Made %.1f seconds of speech.".format(samples.toFloat() / engine.sampleRate)
        } finally {
            step("Crash check, Alfred's voice: releasing the model")
            engine.release()
        }
    }

    private fun smokeSpeaker(): String {
        step("Crash check, speaker: opening the audio output")
        val rate = 24_000
        val out = PcmPlayer(rate)
        try {
            val frames = rate * 3 / 10
            val tone = FloatArray(frames) { i -> (0.2 * sin(2.0 * PI * 440.0 * i / rate)).toFloat() }
            step("Crash check, speaker: playing a beep")
            out.write(tone)
            out.finish(frames.toLong())
            return "OK. A short beep was played. If you heard nothing, raise the media volume."
        } finally {
            step("Crash check, speaker: closing the audio output")
            out.release()
        }
    }

    private suspend fun smokeMic(): String {
        step("Crash check, microphone: opening the microphone")
        var samples = 0L
        var peak = 0f
        MicCapture().capture { chunk ->
            samples += chunk.size
            peak = max(peak, chunk.maxOf { abs(it) })
            samples < SAMPLE_RATE
        }
        return "OK. Read %.1f seconds of audio, loudest level %.2f.".format(samples.toFloat() / SAMPLE_RATE, peak)
    }

    // ---- hearing test ----

    fun toggleListen() {
        if (state.listening) {
            stopListeningRequested = true
            return
        }
        if (state.playingSid != null || state.smokeRunning != null) {
            state = state.copy(error = "Wait for the current test to finish first.")
            return
        }
        if (!models.isInstalled(VoiceModels.ASR) || !models.isInstalled(VoiceModels.VAD)) {
            state = state.copy(error = "Download voice detection and speech recognition first.")
            return
        }
        stopListeningRequested = false
        state = state.copy(listening = true, error = null, partial = "", finalText = "", asrNote = "")
        viewModelScope.launch(Dispatchers.Default) { runListen() }
    }

    private suspend fun runListen() {
        try {
            val detector = loadVad()
            val recognizer = loadAsr()
            detector.reset()
            val session = recognizer.newSession()
            val turn = TurnDetector()
            var samples = 0L
            var lastPartial = ""
            var heardSpeech = false
            var endReason = "stopped by you"

            step("Listening and recognising speech")
            MicCapture().capture { chunk ->
                samples += chunk.size
                detector.accept(chunk)
                session.accept(chunk)
                val speech = detector.isSpeech
                if (speech != state.speechDetected) state = state.copy(speechDetected = speech)
                val text = session.text()
                if (text != lastPartial) {
                    lastPartial = text
                    state = state.copy(partial = text)
                }
                when (turn.onChunk(speech, chunk.size * 1000 / SAMPLE_RATE)) {
                    TurnDetector.Event.SPEECH_STARTED -> { heardSpeech = true; true }
                    TurnDetector.Event.SPEECH_ENDED -> { endReason = "silence after speech"; false }
                    TurnDetector.Event.NO_SPEECH_TIMEOUT -> { endReason = "no speech heard"; false }
                    TurnDetector.Event.MAX_LENGTH -> { endReason = "maximum length"; false }
                    TurnDetector.Event.NONE -> !stopListeningRequested
                }
            }

            step("Finishing speech recognition")
            val t = now()
            val text = session.finish()
            val finishMs = now() - t
            session.close()
            state = state.copy(
                listening = false,
                speechDetected = false,
                partial = "",
                finalText = text.ifBlank { "(nothing recognised)" },
                asrNote = "Heard %.1f s of audio, ended by: %s. Final text took %d ms after the last audio."
                    .format(samples.toFloat() / SAMPLE_RATE, endReason, finishMs) +
                    if (heardSpeech) "" else " No speech was detected.",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            state = state.copy(listening = false, speechDetected = false, error = e.message ?: "The hearing test failed.")
        } finally {
            stepDone()
        }
    }

    // ---- voice audition ----

    fun setSpeed(value: Float) {
        state = state.copy(speed = value)
        settings.speed = value
    }

    fun setTtsText(value: String) {
        state = state.copy(ttsText = value.take(300))
    }

    fun selectVoice(sid: Int) {
        state = state.copy(voiceSid = sid)
        settings.voiceSid = sid
    }

    fun stopSpeech() {
        cancelSpeech = true
        player?.stopNow()
    }

    fun playVoice(sid: Int) {
        if (state.playingSid != null) {
            stopSpeech()
            return
        }
        if (state.listening || state.smokeRunning != null) {
            state = state.copy(error = "Wait for the current test to finish first.")
            return
        }
        if (!models.isInstalled(VoiceModels.TTS)) {
            state = state.copy(error = "Download Alfred's voice first.")
            return
        }
        val text = state.ttsText.trim()
        if (text.isEmpty()) return
        cancelSpeech = false
        state = state.copy(playingSid = sid, error = null)
        val speed = state.speed
        viewModelScope.launch(Dispatchers.Default) {
            var out: PcmPlayer? = null
            try {
                val engine = loadTts()
                val rate = engine.sampleRate
                val pcm = PcmPlayer(rate)
                out = pcm
                player = pcm
                step("Speaking with voice $sid")
                val start = SystemClock.elapsedRealtimeNanos()
                var firstSoundMs = -1L
                var writeNanos = 0L
                var frames = 0L

                // Kokoro can be slower than real time on a phone. Playing each piece as soon as it is made
                // then leaves gaps. So playback is held back until enough speech is queued that the rest
                // can be made before the queue runs dry. If the voice is fast enough there is no wait.
                val pending = ArrayList<FloatArray>()
                var started = false
                val estimatedSeconds = text.length / 14.0 / speed

                fun startPlayback() {
                    firstSoundMs = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
                    val w = SystemClock.elapsedRealtimeNanos()
                    pending.forEach { pcm.write(it) }
                    pending.clear()
                    writeNanos += SystemClock.elapsedRealtimeNanos() - w
                    started = true
                }

                engine.synthesize(text, sid, speed) { chunk ->
                    if (cancelSpeech) return@synthesize false
                    frames += chunk.size
                    if (started) {
                        val w = SystemClock.elapsedRealtimeNanos()
                        pcm.write(chunk)
                        writeNanos += SystemClock.elapsedRealtimeNanos() - w
                    } else {
                        pending.add(chunk)
                        val madeSeconds = frames.toDouble() / rate
                        val workSeconds = (SystemClock.elapsedRealtimeNanos() - start - writeNanos) / 1e9
                        val factor = workSeconds / madeSeconds
                        val needed = if (factor > 1.0) estimatedSeconds * (1.0 - 1.0 / factor) else 0.0
                        if (madeSeconds >= needed) startPlayback()
                    }
                    true
                }
                if (!started && !cancelSpeech) startPlayback()
                // Time spent waiting for the speaker is not synthesis time.
                val computeMs = (SystemClock.elapsedRealtimeNanos() - start - writeNanos) / 1_000_000
                if (cancelSpeech) pcm.stopNow() else pcm.finish(frames)
                val result = TtsResult(maxOf(firstSoundMs, 0L), computeMs, frames.toFloat() / rate)
                state = state.copy(ttsResults = state.ttsResults + (sid to result))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                state = state.copy(error = e.message ?: "Speech synthesis failed.")
            } finally {
                out?.release()
                player = null
                state = state.copy(playingSid = null)
                stepDone()
            }
        }
    }

    // ---- diagnostics ----

    private fun residentMb(): Long = try {
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS:") }
            ?.filter { it.isDigit() }?.toLong()?.div(1024) ?: -1L
    } catch (e: Exception) {
        -1L
    }

    /** Plain text you can paste to Claude. */
    fun report(): String = buildString {
        appendLine("Alfred Voice Lab report")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Memory in use by Alfred: ${residentMb()} MB (native heap ${Debug.getNativeHeapAllocatedSize() / 1_048_576} MB)")
        appendLine("Models on disk: ${models.totalInstalledBytes() / 1_048_576} MB")
        appendLine("Voice threads: ${state.ttsThreads}")
        state.loadNotes.values.forEach { appendLine(it) }
        Smoke.values().forEach { t -> state.smoke[t.key]?.let { appendLine("Crash check, ${t.label}: $it") } }
        if (state.finalText.isNotEmpty()) {
            appendLine("Hearing test: \"${state.finalText}\"")
            appendLine(state.asrNote)
        }
        BRITISH_VOICES.forEach { v ->
            val r = state.ttsResults[v.sid] ?: return@forEach
            appendLine(
                "Voice ${v.name} (id ${v.sid}): first sound ${r.firstAudioMs} ms, synthesis ${r.computeMs} ms " +
                    "for %.1f s of speech, real-time factor %.2f".format(r.audioSeconds, r.realTimeFactor),
            )
        }
        appendLine("Selected voice: ${BRITISH_VOICES.firstOrNull { it.sid == state.voiceSid }?.name ?: state.voiceSid}, speed ${state.speed}")
        val exits = CrashReporter.recentExits(getApplication())
        if (exits.isNotBlank()) {
            appendLine("Recent app exits recorded by Android (newest first):")
            appendLine(exits)
        }
    }

    override fun onCleared() {
        stopSpeech()
        vad?.release()
        asr?.release()
        tts?.release()
        stepDone()
    }
}
