package com.alfred.app.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.alfred.app.ApiException
import com.alfred.app.AuthRepository
import com.alfred.app.SessionStore
import com.alfred.app.access.AssistApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The chat microphone with the server's accurate speech recognition: records until you stop talking (or press
 * the microphone again) and shows the words while you are still talking. A dropped or switching network does
 * not lose the recording: it is sent again, and the last words shown are used if that keeps failing. Needs the
 * voice detection model and a signed-in session; otherwise the phone's own recogniser is used instead.
 *
 * Start, stop and release are called from the main thread; the callbacks run on the main thread.
 */
class AccurateListener(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onProblem: (String) -> Unit,
    private val onPartial: (String) -> Unit = {},
) {
    companion object {
        private const val TAG = "AccurateListener"
        private const val HINT = "Alfred, WhatsApp"
        private const val PARTIAL_EVERY_MS = 2_000

        fun available(context: Context): Boolean =
            HandsFree.isAccurate(context) &&
                ModelManager(context).isInstalled(VoiceModels.VAD) &&
                SessionStore(context).load() != null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())
    private val stopRequested = AtomicBoolean(false)
    private var job: Job? = null

    fun start() {
        job?.cancel()
        stopRequested.set(false)
        onListeningChanged(true)
        job = scope.launch { listenAndTranscribe() }
    }

    /** Ends the recording now; what was said so far is still turned into text. */
    fun stop() {
        stopRequested.set(true)
    }

    fun release() {
        stopRequested.set(true)
        job?.cancel()
    }

    private suspend fun listenAndTranscribe() {
        val audio = ArrayList<FloatArray>()
        var heard = false
        var millis = 0
        var sentAt = 0
        var latest = ""
        var previews = true
        var preview: Job? = null
        try {
            val store = SessionStore(context)
            val api = AssistApi(store, AuthRepository(store))
            val detector = SileroVad(ModelManager(context).file(VoiceModels.VAD, "silero_vad.onnx").absolutePath)
            try {
                val turn = TurnDetector(endSilenceMs = 1_500, noSpeechTimeoutMs = 8_000)
                MicCapture().capture(512) { chunk ->
                    audio.add(chunk)
                    millis += chunk.size * 1000 / SAMPLE_RATE
                    detector.accept(chunk)
                    val event = turn.onChunk(detector.isSpeech, chunk.size * 1000 / SAMPLE_RATE)
                    if (event == TurnDetector.Event.SPEECH_STARTED) heard = true
                    if (heard && previews && preview?.isActive != true && millis - sentAt >= PARTIAL_EVERY_MS) {
                        sentAt = millis
                        val soFar = audio.toList()
                        preview = scope.launch(Dispatchers.IO) {
                            try {
                                val words = withTimeout(8_000) { transcribe(api, soFar) }
                                if (words.isNotBlank()) {
                                    latest = words
                                    main.post { onPartial(words) }
                                }
                            } catch (e: Exception) {
                                previews = false // keep the allowance for the real one
                                Log.w(TAG, "Preview failed", e)
                            }
                        }
                    }
                    !stopRequested.get() &&
                        event != TurnDetector.Event.SPEECH_ENDED &&
                        event != TurnDetector.Event.MAX_LENGTH &&
                        event != TurnDetector.Event.NO_SPEECH_TIMEOUT
                }
            } finally {
                detector.release()
            }
            preview?.cancel()
            // Pressing stop means you said something, even if it was too quiet to be noticed.
            if (!heard && !(stopRequested.get() && millis > 1_000)) {
                main.post {
                    onListeningChanged(false)
                    onProblem("I did not hear anything. Try again.")
                }
                return
            }
            var text: String? = null
            var failure: Exception? = null
            var attempt = 0
            while (text == null && attempt < 5) {
                try {
                    text = withTimeout(15_000) { transcribe(api, audio) }.trim()
                } catch (e: Exception) {
                    if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                    failure = e
                    attempt++
                    delay(1_500)
                }
            }
            val result = text?.ifBlank { latest } ?: latest
            main.post {
                onListeningChanged(false)
                when {
                    result.isNotBlank() -> onText(result)
                    failure != null -> onProblem("I could not reach the server: ${failure?.message.orEmpty().take(120)}")
                    else -> onProblem("I did not catch that. Try again.")
                }
            }
        } catch (e: CancellationException) {
            main.post { onListeningChanged(false) }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Accurate listening failed", e)
            val why = if (e is ApiException && e.code == 401) "Your sign-in has expired." else e.javaClass.simpleName
            main.post {
                onListeningChanged(false)
                onProblem("I could not understand you just now: $why")
            }
        }
    }

    private suspend fun transcribe(api: AssistApi, audio: List<FloatArray>): String =
        api.transcribe(WavEncoder.base64(WavEncoder.encode(audio, SAMPLE_RATE)), HINT)
}
