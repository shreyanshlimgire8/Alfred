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
import android.speech.tts.UtteranceProgressListener
import com.alfred.app.voice.AccurateListener
import com.alfred.app.voice.AlfredSpeaker
import com.alfred.app.voice.ReplyTiming
import com.alfred.app.voice.SpeechStreamCutter
import com.alfred.app.voice.VoiceSettingsRepository
import java.util.Locale

/**
 * Speech to text (device speech recognizer) and text to speech. Replies are spoken while they are still
 * being written: [beginSpeech], [speakMore] for each arriving piece of text, [endSpeech].
 *
 * The voice is the phone's own (starts at once) or, if chosen in Voice Lab and downloaded, Alfred's Kokoro
 * voice. Main thread only (except [isSpeaking]).
 */
class Voice(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onPartialText: (String) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onProblem: (String) -> Unit,
) {
    private var recognizer: SpeechRecognizer? = null
    private val accurate = AccurateListener(context, onText, onListeningChanged, onProblem, onPartialText)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val speaker = AlfredSpeaker.get(context)
    private val settings = VoiceSettingsRepository(context)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var cutter: SpeechStreamCutter? = null
    private var fed = false
    @Volatile private var useAlfred = false
    private var phoneStarted = false
    private var utteranceCounter = 0
    private val phoneQueue = ArrayDeque<String>()

    private var heard = ""

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            ReplyTiming.endOfSpeech()
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onError(error: Int) {
            onListeningChanged(false)
            // Words already heard are never thrown away, even if the network dropped.
            if (heard.isNotBlank() && error != SpeechRecognizer.ERROR_CLIENT) {
                val kept = heard
                heard = ""
                onText(kept)
                return
            }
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
            ReplyTiming.textReady()
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            heard = ""
            if (!text.isNullOrBlank()) onText(text)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) {
                heard = text
                onPartialText(text)
            }
        }
    }

    fun startListening() {
        stopSpeaking()
        if (!SpeechRecognizer.isRecognitionAvailable(context) && AccurateListener.available(context)) {
            // The server's recogniser is far more accurate than the phone's own.
            if (settings.chatVoice == "alfred") speaker.warmUp() else ensurePhoneVoice()
            accurate.start()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onProblem("Speech recognition is not available on this phone.")
            return
        }
        // Get the chosen voice ready while you talk, so the reply does not wait for it.
        if (settings.chatVoice == "alfred") speaker.warmUp() else ensurePhoneVoice()
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // Decide sooner that you have finished talking (the usual wait is about two seconds).
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
        }
        heard = ""
        onListeningChanged(true)
        r.startListening(intent)
    }

    fun stopListening() {
        accurate.stop()
        recognizer?.stopListening()
    }

    // ---- speaking, piece by piece while the reply is still arriving ----

    /** A reply is about to arrive. Replaces anything being said. */
    fun beginSpeech() {
        stopSpeaking()
        ReplyTiming.sent()
        cutter = SpeechStreamCutter()
        fed = false
        phoneStarted = false
        useAlfred = settings.chatVoice == "alfred" && speaker.begin { mainHandler.post { useAlfred = false } }
        if (!useAlfred) ensurePhoneVoice()
    }

    /** More of the reply arrived. */
    fun speakMore(text: String) {
        val c = cutter ?: return
        if (text.isNotEmpty()) {
            fed = true
            ReplyTiming.firstWord()
        }
        c.add(text).forEach { say(it) }
    }

    /** The reply is complete. [fullText] is used only if nothing arrived piece by piece. */
    fun endSpeech(fullText: String) {
        val c = cutter ?: return
        if (!fed) {
            ReplyTiming.firstWord()
            c.add(fullText)
        }
        c.flush().forEach { say(it) }
        cutter = null
        if (useAlfred) speaker.end()
    }

    /** Speaks a whole text at once. */
    fun speak(text: String) {
        beginSpeech()
        endSpeech(text)
    }

    /** True while anything is being said or waiting to be said. Safe to call from any thread. */
    fun isSpeaking(): Boolean =
        if (useAlfred) {
            speaker.isBusy()
        } else {
            phoneQueue.isNotEmpty() || runCatching { tts?.isSpeaking == true }.getOrDefault(false)
        }

    fun stopSpeaking() {
        speaker.stop()
        cutter = null
        phoneQueue.clear()
        phoneStarted = false
        tts?.stop()
    }

    private fun say(piece: String) {
        ReplyTiming.firstPiece()
        if (useAlfred) speaker.feed(piece) else speakWithPhoneVoice(piece)
    }

    private fun ensurePhoneVoice() {
        if (tts != null) return
        tts = TextToSpeech(context) { status ->
            mainHandler.post {
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = Locale.getDefault()
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            ReplyTiming.sound()
                        }

                        override fun onDone(utteranceId: String?) {}

                        @Deprecated("Required by the base class")
                        override fun onError(utteranceId: String?) {}
                    })
                    while (phoneQueue.isNotEmpty()) speakWithPhoneVoice(phoneQueue.removeFirst())
                }
            }
        }
    }

    private fun speakWithPhoneVoice(piece: String) {
        ensurePhoneVoice()
        if (!ttsReady) {
            phoneQueue.addLast(piece)
            return
        }
        val mode = if (phoneStarted) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
        phoneStarted = true
        tts?.speak(piece, mode, null, "alfred-${utteranceCounter++}")
    }

    fun shutdown() {
        accurate.release()
        recognizer?.destroy()
        recognizer = null
        speaker.release()
        tts?.shutdown()
        tts = null
    }
}
