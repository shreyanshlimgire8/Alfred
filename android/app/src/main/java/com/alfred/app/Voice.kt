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
    private val said = StringBuilder()
    private var wantMore = false
    private var live = false
    private var request: Intent? = null

    private fun deliver() {
        mainHandler.removeCallbacks(giveUp)
        live = false
        wantMore = false
        val text = listOf(said.toString(), heard).filter { it.isNotBlank() }.joinToString(" ").trim()
        said.setLength(0)
        heard = ""
        onListeningChanged(false)
        if (text.isNotEmpty()) onText(text)
    }

    private val giveUp: Runnable = Runnable {
        recognizer?.cancel()
        deliver()
    }

    private fun keep(text: String) {
        if (text.isNotBlank()) {
            if (said.isNotEmpty()) said.append(' ')
            said.append(text)
        }
        heard = ""
    }

    /** The phone's recogniser stops at every pause, so it is started again until the mic is tapped off. */
    private fun again() {
        val next = request ?: return
        mainHandler.postDelayed({ if (wantMore) recognizer?.startListening(next) }, 120)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onError(error: Int) {
            if (!live) return
            keep(heard)
            val pause = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
            if (wantMore && pause) {
                again()
                return
            }
            if (said.isEmpty() && wantMore) {
                onProblem(
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        "Alfred needs microphone permission to hear you."
                    } else {
                        "Voice recognition failed (code $error). Try again."
                    },
                )
            }
            deliver()
        }

        override fun onResults(results: Bundle?) {
            if (!live) return
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            keep(text ?: heard)
            if (wantMore) again() else deliver()
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!live) return
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) {
                heard = text
                onPartialText(listOf(said.toString(), text).filter { it.isNotEmpty() }.joinToString(" "))
            }
        }
    }

    fun startListening() {
        stopSpeaking()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            if (AccurateListener.available(context)) {
                val listener = accurate ?: AccurateListener(context, onText, onListeningChanged, onProblem, onPartialText)
                    .also { accurate = it }
                listener.start()
            } else {
                onProblem("Speech recognition isn't available on this device.")
            }
            return
        }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        val next = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
        }
        request = next
        said.setLength(0)
        heard = ""
        wantMore = true
        live = true
        onListeningChanged(true)
        r.startListening(next)
    }

    fun stopListening() {
        accurate?.stop()
        if (!live) return
        wantMore = false
        recognizer?.stopListening()
        mainHandler.postDelayed(giveUp, 1500)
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
