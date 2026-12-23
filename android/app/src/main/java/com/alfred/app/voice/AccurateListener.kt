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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The chat microphone with the server's accurate speech recognition: records until you stop talking (or press
 * the microphone again), then sends the recording to the server and returns the text. Needs the voice
 * detection model from Voice Lab and a signed-in session; otherwise [available] is false and the phone's own
 * recogniser is used instead.
 *
 * Start, stop and release are called from the main thread; the callbacks run on the main thread.
 */
class AccurateListener(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onProblem: (String) -> Unit,
) {
    companion object {
        private const val TAG = "AccurateListener"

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
        try {
            val detector = SileroVad(ModelManager(context).file(VoiceModels.VAD, "silero_vad.onnx").absolutePath)
            try {
                val turn = TurnDetector(endSilenceMs = 600, noSpeechTimeoutMs = 8_000)
                MicCapture().capture(512) { chunk ->
                    audio.add(chunk)
                    detector.accept(chunk)
                    val event = turn.onChunk(detector.isSpeech, chunk.size * 1000 / SAMPLE_RATE)
                    if (event == TurnDetector.Event.SPEECH_STARTED) heard = true
                    !stopRequested.get() &&
                        event != TurnDetector.Event.SPEECH_ENDED &&
                        event != TurnDetector.Event.MAX_LENGTH &&
                        event != TurnDetector.Event.NO_SPEECH_TIMEOUT
                }
            } finally {
                detector.release()
            }
            main.post { onListeningChanged(false) }
            if (!heard) {
                main.post { onProblem("I did not hear anything. Try again.") }
                return
            }
            val store = SessionStore(context)
            val api = AssistApi(store, AuthRepository(store))
            val text = withTimeout(15_000) {
                api.transcribe(WavEncoder.base64(WavEncoder.encode(audio, SAMPLE_RATE)), "Alfred, WhatsApp")
            }.trim()
            main.post { if (text.isBlank()) onProblem("I did not catch that. Try again.") else onText(text) }
        } catch (e: CancellationException) {
            main.post { onListeningChanged(false) }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Accurate listening failed", e)
            // Say what actually went wrong (the server's own reason when it gave one).
            val why = when {
                e is ApiException && e.code == 401 -> "Your sign-in has expired."
                e is ApiException -> (e.message ?: "").take(140)
                else -> e.javaClass.simpleName
            }
            main.post {
                onListeningChanged(false)
                onProblem("I could not understand you just now: $why")
            }
        }
    }
}
