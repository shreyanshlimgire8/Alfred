package com.alfred.app.voice

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One request heard by the phone's speech service (the one Google's assistant uses on most phones). The
 * words appear while you speak and the result is ready as soon as you stop, with no models to load.
 */
class FastListener(private val context: Context) {
    sealed class Result {
        class Heard(val text: String) : Result()
        object Silence : Result()

        /** The service can't be used right now; listen with Alfred's own models instead. */
        object Unavailable : Result()
    }

    private val main = Handler(Looper.getMainLooper())

    private fun online(): Boolean {
        val network = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val active = network.getNetworkCapabilities(network.activeNetwork) ?: return false
        return active.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Blocks the calling (background) thread until you finish speaking. */
    fun listen(
        noSpeechMs: Long,
        stillWanted: () -> Boolean,
        onReady: () -> Unit,
        onPartial: (String) -> Unit,
    ): Result {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return Result.Unavailable
        val done = CountDownLatch(1)
        var result: Result = Result.Unavailable
        var partial = ""
        val ready = AtomicBoolean(false)
        val speaking = AtomicBoolean(false)
        var recognizer: SpeechRecognizer? = null

        fun finish(r: Result) {
            if (done.count == 0L) return
            result = r
            done.countDown()
        }

        fun first(bundle: Bundle?): String =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim() ?: ""

        val listener = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                ready.set(true)
                onReady()
            }

            override fun onBeginningOfSpeech() {
                speaking.set(true)
            }

            override fun onRmsChanged(rmsdB: Float) {
                VoiceLevel.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                ReplyTiming.endOfSpeech()
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                val text = first(partialResults)
                if (text.isNotEmpty()) {
                    speaking.set(true)
                    partial = text
                    onPartial(text)
                }
            }

            override fun onResults(results: Bundle?) {
                val text = first(results).ifEmpty { partial }
                finish(if (text.isEmpty()) Result.Silence else Result.Heard(text))
            }

            override fun onError(error: Int) {
                finish(
                    when {
                        partial.isNotEmpty() -> Result.Heard(partial)
                        error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Result.Silence
                        else -> Result.Unavailable
                    },
                )
            }
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)

        // Without internet, use the language pack downloaded on the phone.
        if (!online()) intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

        main.post {
            try {
                val r = SpeechRecognizer.createSpeechRecognizer(context)
                recognizer = r
                r.setRecognitionListener(listener)
                r.startListening(intent)
            } catch (e: Exception) {
                finish(Result.Unavailable)
            }
        }

        val start = SystemClock.elapsedRealtime()
        try {
            while (!done.await(100, TimeUnit.MILLISECONDS)) {
                val waited = SystemClock.elapsedRealtime() - start
                if (!stillWanted()) return Result.Silence
                if (!ready.get() && waited > 3_000) return Result.Unavailable
                if (!speaking.get() && waited > noSpeechMs) return Result.Silence
                if (waited > 25_000) return if (partial.isEmpty()) Result.Silence else Result.Heard(partial)
            }
            return result
        } finally {
            main.post { runCatching { recognizer?.destroy() } }
        }
    }
}
