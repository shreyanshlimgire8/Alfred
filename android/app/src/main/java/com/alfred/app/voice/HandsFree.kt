package com.alfred.app.voice

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import com.alfred.app.ActionExecutor
import com.alfred.app.ActionItem
import com.alfred.app.ApiException
import com.alfred.app.AuthRepository
import com.alfred.app.BackendRepository
import com.alfred.app.ChatEvent
import com.alfred.app.CrashReporter
import com.alfred.app.SessionStore
import com.alfred.app.Voice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** The listening models, kept loaded for a while after use because loading the recogniser takes seconds. */
private object HandsFreeEngines {
    private const val IDLE_UNLOAD_MS = 600_000L
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "alfred-hf-unload").apply { isDaemon = true } }
    private var vad: VoiceActivityDetector? = null
    private var asr: OfflineSpeechRecognizer? = null
    private var unload: ScheduledFuture<*>? = null

    @Synchronized
    fun get(context: Context): Pair<VoiceActivityDetector, OfflineSpeechRecognizer> {
        unload?.cancel(false)
        val models = ModelManager(context)
        val detector = vad ?: SileroVad(models.file(VoiceModels.VAD, "silero_vad.onnx").absolutePath).also { vad = it }
        val recognizer = asr ?: SherpaRecognizer(models.dir(VoiceModels.ASR)).also { asr = it }
        return detector to recognizer
    }

    @Synchronized
    fun idle() {
        unload?.cancel(false)
        unload = timer.schedule({ release() }, IDLE_UNLOAD_MS, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun release() {
        vad?.release()
        vad = null
        asr?.release()
        asr = null
    }
}

/**
 * A conversation without opening Alfred: after the wake word, listens for the request with the on-device
 * recogniser, sends it to the same chat backend the app uses, and speaks the answer while it is still being
 * written. After an answer it listens once more for a follow-up, up to [MAX_TURNS] turns, then goes back to
 * waiting for the wake word.
 *
 * The microphone is opened at once and the models load while you are already talking; what you said while
 * they loaded is kept and caught up on.
 *
 * Android does not let a background service open other apps, so alarms, timers, calls and the like cannot be
 * done here. Each becomes a notification you tap to confirm.
 *
 * The companion object holds the settings and readiness checks.
 */
class HandsFree(private val context: Context) {
    companion object {
        private const val PREFS = "alfred_wake"
        private const val TAG = "HandsFree"
        private const val MAX_TURNS = 4
        private const val CHANNEL_HEARD = "wake_heard"
        private const val RECENT_CONVERSATION_MS = 10 * 60_000L

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("hands_free", true)

        fun setEnabled(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("hands_free", on).apply()
        }

        /** What is missing for hands-free to work, or null if everything it needs is there. */
        fun missing(context: Context): String? {
            val models = ModelManager(context)
            if (!models.isInstalled(VoiceModels.VAD)) return "download Voice detection in Voice Lab (step 1)"
            if (!models.isInstalled(VoiceModels.ASR)) return "download Speech recognition in Voice Lab (step 1)"
            if (SessionStore(context).load() == null) return "sign in to Alfred"
            return null
        }

        fun ready(context: Context): Boolean = isEnabled(context) && missing(context) == null
    }

    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("alfred_handsfree", Context.MODE_PRIVATE)
    private val notes = context.getSystemService(NotificationManager::class.java)

    @Volatile private var voice: Voice? = null

    /** Runs [block] on the main thread with the (lazily made) voice. Voice must only be used there. */
    private fun withVoice(block: (Voice) -> Unit) {
        main.post {
            val v = voice ?: Voice(
                context,
                onText = {},
                onPartialText = {},
                onListeningChanged = {},
                onProblem = {},
            ).also { voice = it }
            block(v)
        }
    }

    private fun recentConversation(): String? {
        val id = prefs.getString("conversation", null) ?: return null
        val at = prefs.getLong("conversation_at", 0L)
        return if (System.currentTimeMillis() - at < RECENT_CONVERSATION_MS) id else null
    }

    private fun remember(id: String) {
        prefs.edit().putString("conversation", id).putLong("conversation_at", System.currentTimeMillis()).apply()
    }

    /** Runs the whole exchange. Blocks the calling (background) thread until it is over. */
    fun converse(stillWanted: () -> Boolean) {
        val store = SessionStore(context)
        val backend = BackendRepository(AuthRepository(store), store)
        var conversationId = recentConversation()
        var turns = 0
        try {
            while (turns < MAX_TURNS && stillWanted()) {
                WakeStatus.state = "Listening to you"
                val text = listenForCommand(if (turns == 0) 8_000 else 5_000, stillWanted)
                if (text == null) {
                    if (turns == 0) say("I didn't catch that.", stillWanted)
                    break
                }
                WakeStatus.state = "Alfred is answering"
                val result = reply(backend, text, conversationId, stillWanted)
                result.conversationId?.let {
                    conversationId = it
                    remember(it)
                }
                if (!result.ok) break
                turns++
            }
        } finally {
            withVoice { it.stopSpeaking() }
            HandsFreeEngines.idle()
            CrashReporter.clearBreadcrumb(context)
        }
    }

    /**
     * Listens until you stop talking and returns what you said, or null if nothing clear was said within
     * [noSpeechMs]. The microphone starts first; the models load in parallel and catch up on what was recorded.
     */
    private fun listenForCommand(noSpeechMs: Int, stillWanted: () -> Boolean): String? = runBlocking {
        val chunks = Channel<FloatArray>(Channel.UNLIMITED)
        val stop = AtomicBoolean(false)
        val mic = launch(Dispatchers.IO) {
            try {
                MicCapture().capture(512) { chunk ->
                    chunks.trySend(chunk)
                    !stop.get()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "The microphone failed", e)
            } finally {
                chunks.close()
            }
        }
        try {
            CrashReporter.breadcrumb(context, "Hands-free: loading the listening models")
            val (detector, recognizer) = withContext(Dispatchers.Default) { HandsFreeEngines.get(context) }
            CrashReporter.breadcrumb(context, "Hands-free: listening")
            val session = recognizer.newSession()
            detector.reset()
            val turn = TurnDetector(noSpeechTimeoutMs = noSpeechMs)
            var heard = false
            try {
                for (chunk in chunks) {
                    if (!stillWanted()) break
                    detector.accept(chunk)
                    session.accept(chunk)
                    val event = turn.onChunk(detector.isSpeech, chunk.size * 1000 / SAMPLE_RATE)
                    if (event == TurnDetector.Event.SPEECH_STARTED) heard = true
                    if (event == TurnDetector.Event.SPEECH_ENDED ||
                        event == TurnDetector.Event.MAX_LENGTH ||
                        event == TurnDetector.Event.NO_SPEECH_TIMEOUT
                    ) {
                        break
                    }
                }
                if (heard) session.finish().trim().ifBlank { null } else null
            } finally {
                stop.set(true)
                session.close()
            }
        } finally {
            stop.set(true)
            mic.cancelAndJoin()
        }
    }

    private class Reply(val ok: Boolean, val conversationId: String?)

    /** Sends [text] to the backend and speaks the answer as it streams in. */
    private fun reply(backend: BackendRepository, text: String, conversationId: String?, stillWanted: () -> Boolean): Reply {
        val actions = ArrayList<ActionItem>()
        var newConversation = conversationId
        var full = ""
        var problem: String? = null
        withVoice { it.beginSpeech() }
        try {
            runBlocking {
                val zone = ZoneId.systemDefault()
                val now = ZonedDateTime.now(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                backend.chatStream(conversationId, text, now, zone.id).collect { ev ->
                    when (ev) {
                        is ChatEvent.Meta -> newConversation = ev.conversationId
                        is ChatEvent.Delta -> withVoice { it.speakMore(ev.text) }
                        is ChatEvent.Action -> actions.add(ev.item)
                        is ChatEvent.Done -> full = ev.message.content
                        is ChatEvent.Failure -> throw ApiException(500, ev.detail)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            Log.w(TAG, "Chat failed", e)
            problem = if (e.code == 401) {
                "Your sign-in has expired. Open Alfred and sign in again."
            } else {
                "Sorry, I could not get an answer just now."
            }
        } catch (e: Exception) {
            Log.w(TAG, "Chat failed", e)
            problem = "Sorry, I could not get an answer just now."
        }
        if (problem != null) {
            withVoice { it.stopSpeaking() }
            say(problem, stillWanted)
            return Reply(false, newConversation)
        }
        withVoice { it.endSpeech(full) }
        waitUntilSilent(stillWanted)
        if (actions.isNotEmpty()) {
            val prepared = runBlocking { prepareActions(actions) }
            if (prepared > 0) {
                say("I have left that on your screen. Tap the notification to confirm.", stillWanted)
            }
        }
        return Reply(true, newConversation)
    }

    /** Posts one "tap to do it" notification per action. Returns how many were posted. */
    private suspend fun prepareActions(items: List<ActionItem>): Int {
        var posted = 0
        items.forEachIndexed { index, item ->
            val (intent, problem) = ActionExecutor.intentFor(context, item.name, item.args)
            val tap = intent?.let {
                PendingIntent.getActivity(
                    context, 200 + index, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            val builder = NotificationCompat.Builder(context, CHANNEL_HEARD)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Alfred: ${item.summary}")
                .setContentText(if (tap != null) "Tap to do it" else (problem ?: "This could not be prepared."))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
            if (tap != null) builder.setContentIntent(tap)
            runCatching { notes.notify(300 + index, builder.build()) }
            if (tap != null) posted++
        }
        return posted
    }

    private fun say(text: String, stillWanted: () -> Boolean) {
        withVoice { it.speak(text) }
        waitUntilSilent(stillWanted)
    }

    /** Waits for the spoken reply to finish so Alfred does not hear himself. */
    private fun waitUntilSilent(stillWanted: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        var started = false
        var quiet = 0
        while (stillWanted() && SystemClock.elapsedRealtime() - start < 120_000) {
            val speaking = voice?.isSpeaking() == true
            if (speaking) {
                started = true
                quiet = 0
            } else if (started || SystemClock.elapsedRealtime() - start > 4_000) {
                quiet++
                if (quiet >= 3) return
            }
            Thread.sleep(250)
        }
    }
}

/** The hands-free switch and what it needs, shown in Voice Lab. */
@Composable
fun HandsFreePanel() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(HandsFree.isEnabled(ctx)) }
    val missing = remember(on) { HandsFree.missing(ctx) }
    Text("Hands-free", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "After the wake word, talk to Alfred without opening the app: say what you want, hear the answer, " +
                    "then say a follow-up within a few seconds or stay quiet to end. Requests that open other apps " +
                    "(alarms, timers, calls) become a notification you tap, because Android does not let a " +
                    "background service open apps. Uses the on-device speech recognition from step 1.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(
                    checked = on,
                    onCheckedChange = {
                        on = it
                        HandsFree.setEnabled(ctx, it)
                    },
                )
                Text(if (on) "Answer out loud after the wake word" else "Off: the wake word only shows a Tap to talk notification")
            }
            if (on && missing != null) {
                Text(
                    "Not ready yet: $missing.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
