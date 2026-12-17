package com.alfred.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.alfred.app.voice.AlfredSpeaker
import java.util.Locale

/**
 * Speech to text (device speech recognizer) and text to speech. Replies are spoken with the Kokoro voice
 * chosen in Voice Lab when it is downloaded, otherwise with the phone's own voice. Main thread only.
 */
class Voice(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onPartialText: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onProblem: (String) -> Unit,
) {
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null
    private val speaker = AlfredSpeaker.get(context)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onError(error: Int) {
            onListeningChanged(false)
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    onProblem("Didn't catch that. Tap Mic and try again.")
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    onProblem("Microphone permission is needed for voice.")
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    onProblem("Speech recognition needs an internet connection right now.")
                SpeechRecognizer.ERROR_CLIENT -> Unit
                else -> onProblem("Speech recognition error ($error).")
            }
        }

        override fun onResults(results: Bundle?) {
            onListeningChanged(false)
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) onText(text)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) onPartialText(text)
        }
    }

    fun startListening() {
        stopSpeaking()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onProblem("Speech recognition is not available on this phone.")
            return
        }
        // Load Alfred's voice while you talk, so the reply does not wait for it.
        speaker.warmUp()
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        onListeningChanged(true)
        r.startListening(intent)
    }

    fun stopListening() {
        recognizer?.stopListening()
    }

    fun speak(text: String) {
        val clean = text.replace(Regex("[*_#`>]"), "").trim()
        if (clean.isEmpty()) return
        pendingSpeech = null
        tts?.stop()
        val handled = speaker.speak(clean) { mainHandler.post { speakWithPhoneVoice(clean) } }
        if (!handled) speakWithPhoneVoice(clean)
    }

    private fun speakWithPhoneVoice(clean: String) {
        val engine = tts
        if (engine == null) {
            pendingSpeech = clean
            tts = TextToSpeech(context) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = Locale.getDefault()
                    pendingSpeech?.let { tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "alfred") }
                }
                pendingSpeech = null
            }
        } else if (ttsReady) {
            engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "alfred")
        } else {
            pendingSpeech = clean
        }
    }

    fun stopSpeaking() {
        speaker.stop()
        pendingSpeech = null
        tts?.stop()
    }

    fun shutdown() {
        recognizer?.destroy()
        recognizer = null
        speaker.release()
        tts?.shutdown()
        tts = null
    }
}
