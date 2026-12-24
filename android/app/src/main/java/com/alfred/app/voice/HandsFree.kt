package com.alfred.app.voice

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.alfred.app.access.AssistApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean

/** The listening models, kept loaded while the wake word runs because loading them takes seconds. */
private object HandsFreeEngines {
    private var vad: VoiceActivityDetector? = null
    private var asr: OfflineSpeechRecognizer? = null

    @Synchronized
    fun get(context: Context): Pair<VoiceActivityDetector, OfflineSpeechRecognizer> {
        val models = ModelManager(context)
        val detector = vad ?: SileroVad(models.file(VoiceModels.VAD, "silero_vad.onnx").absolutePath).also { vad = it }
        val recognizer = asr ?: SherpaRecognizer(models.dir(VoiceModels.ASR)).also { asr = it }
        return detector to recognizer
    }

    @Synchronized
    fun release() {
        vad?.release()
        vad = null
        asr?.release()
        asr = null
    }
}

/**
 * A conversation without opening Alfred. After the wake word it listens for the request with the on-device
 * recogniser, sends it to the same chat backend the app uses, and speaks the answer while it is still being
 * written. After an answer it listens once more for a follow-up, up to [MAX_TURNS] turns, then goes back to
 * waiting for the wake word.
 *
 * - What was said just before and after the wake word is kept (see `preroll`), so "Hey Alfred, what time is
 *   it" in one breath works; if only the wake phrase was said, it waits for the request.
 * - A panel at the top of the screen shows the words as they are heard and then the reply ([AlfredIsland]).
 * - With the "Display over other apps" permission, requests that open other apps (alarms, timers, calls) are
 *   done straight away, because Android allows an app with a visible window to start them. Without it each
 *   becomes a notification to tap.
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

        /** Saying just one of these ends the conversation. */
        private val GOODBYE = Regex(
            "(stop|cancel|never ?mind|that'?s all|that is all|no thanks|thank you|thanks|bye|goodbye)( alfred)?[.!]?",
            RegexOption.IGNORE_CASE,
        )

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

        /**
         * With this on, what you said is also sent to the server's speech recognition, which is far more
         * accurate than the on-device one; the on-device text is used if that is unavailable or too slow.
         */
        fun isAccurate(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("accurate_listening", true)

        fun setAccurate(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("accurate_listening", on).apply()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("alfred_handsfree", Context.MODE_PRIVATE)
    private val notes = context.getSystemService(NotificationManager::class.java)
    private val island = AlfredIsland(context)
    private val fast = FastListener(context)
    private val bargeIn = BargeIn(context)

    /** Gets the voice and the listening models ready before the first wake word. */
    fun warmUp() {
        withVoice {
            it.beginSpeech()
            it.stopSpeaking()
        }
        HandsFreeEngines.get(context)
    }

    /** Frees the listening models. Call from the thread that runs [converse]. */
    fun release() {
        bargeIn.release()
        HandsFreeEngines.release()
    }

    private fun beep() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 150)
            main.postDelayed({ tone.release() }, 400)
        }
    }

    /**
     * One request after the wake phrase (or a follow-up). Uses the phone's speech service, which is quick and
     * accurate; Alfred's own models take over if it can't be used.
     */
    private fun hear(
        noSpeechMs: Int,
        stillWanted: () -> Boolean,
        stripPhrase: String?,
        api: AssistApi,
        onReady: () -> Unit,
    ): String? {
        val result = fast.listen(noSpeechMs.toLong(), stillWanted, onReady) { island.body(it) }
        return when (result) {
            is FastListener.Result.Heard ->
                if (stripPhrase != null) WakeStrip.strip(result.text, stripPhrase) else result.text
            FastListener.Result.Silence -> null
            FastListener.Result.Unavailable -> {
                onReady()
                listenForCommand(noSpeechMs, stillWanted, emptyList(), null, api)
            }
        }
    }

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

    /**
     * Runs the whole exchange. Blocks the calling (background) thread until it is over. [preroll] is the audio
     * heard around the wake word, already at the right volume. [stillTalking] means you carried on speaking
     * straight after the wake word, so the request starts inside that audio.
     */
    fun converse(callerWanted: () -> Boolean, preroll: List<FloatArray> = emptyList(), stillTalking: Boolean = false) {
        island.resetDismissed()
        // Tapping the panel at the top of the screen sends Alfred away.
        val stillWanted: () -> Boolean = { callerWanted() && !island.dismissed }
        val store = SessionStore(context)
        val backend = BackendRepository(AuthRepository(store), store)
        val assist = AssistApi(store, AuthRepository(store))
        val phrase = WakeSettings(context).phrase
        var conversationId = recentConversation()
        var turns = 0
        island.show("LISTENING")
        try {
            while (turns < MAX_TURNS && stillWanted()) {
                WakeStatus.state = "Listening to you"
                island.heading("LISTENING")
                island.body("")
                var text: String? = when {
                    turns == 0 && stillTalking -> listenForCommand(8_000, stillWanted, preroll, phrase, assist)
                    turns == 0 -> hear(8_000, stillWanted, phrase, assist) { beep() }
                    else -> hear(5_000, stillWanted, null, assist) {}
                }
                if (turns == 0 && text != null && text.isBlank()) {
                    // Only the wake phrase was said: wait for the request itself.
                    island.body("At your service.")
                    text = hear(8_000, stillWanted, null, assist) { beep() }
                }
                if (text.isNullOrBlank()) {
                    if (turns == 0) say("I didn't catch that.", stillWanted)
                    break
                }
                if (GOODBYE.matches(text.trim())) break
                island.heading("YOU")
                island.body(text)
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
            island.hide(1500)
            CrashReporter.clearBreadcrumb(context)
        }
    }

    /**
     * Listens until you stop talking and returns what you said. Returns null if nothing clear was said within
     * [noSpeechMs]. With [stripPhrase] the wake phrase is removed from the start, which can leave an empty
     * string (only the phrase was said). The microphone starts first; the models load in parallel and catch up
     * on what was recorded, after the [preroll] audio.
     */
    private fun listenForCommand(
        noSpeechMs: Int,
        stillWanted: () -> Boolean,
        preroll: List<FloatArray>,
        stripPhrase: String?,
        api: AssistApi?,
    ): String? = runBlocking {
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
            var count = 0
            val recorded = ArrayList<FloatArray>() // everything heard this turn, for the accurate recogniser

            /** Feeds one chunk; true when the turn is over. */
            fun step(chunk: FloatArray): Boolean {
                recorded.add(chunk)
                detector.accept(chunk)
                session.accept(chunk)
                count++
                if (count % 4 == 0) {
                    island.level(minOf(1f, MicGain.rms(chunk) * 10f))
                    val said = session.text().trim()
                    val shown = if (stripPhrase != null) WakeStrip.strip(said, stripPhrase) else said
                    island.body(shown.ifBlank { "..." })
                }
                val event = turn.onChunk(detector.isSpeech, chunk.size * 1000 / SAMPLE_RATE)
                if (event == TurnDetector.Event.SPEECH_STARTED) heard = true
                return event == TurnDetector.Event.SPEECH_ENDED ||
                    event == TurnDetector.Event.MAX_LENGTH ||
                    event == TurnDetector.Event.NO_SPEECH_TIMEOUT
            }

            try {
                var finished = false
                for (chunk in preroll) {
                    if (step(chunk)) {
                        finished = true
                        break
                    }
                }
                if (!finished) {
                    for (chunk in chunks) {
                        if (!stillWanted()) break
                        if (step(chunk)) break
                    }
                }
                if (!heard) {
                    null
                } else {
                    val local = session.finish().trim()
                    val raw = accurateText(api, recorded) ?: local
                    when {
                        raw.isBlank() -> null
                        stripPhrase != null -> WakeStrip.strip(raw, stripPhrase)
                        else -> raw
                    }
                }
            } finally {
                stop.set(true)
                session.close()
            }
        } finally {
            stop.set(true)
            mic.cancelAndJoin()
        }
    }

    /**
     * What the server's speech recognition heard in [audio], or null if it is switched off, the request failed
     * or nothing came back in time (the on-device text is used then).
     */
    private suspend fun accurateText(api: AssistApi?, audio: List<FloatArray>): String? {
        if (api == null || audio.isEmpty() || !isAccurate(context)) return null
        island.body("...")
        return try {
            withTimeout(9_000) {
                val wav = WavEncoder.encode(audio, SAMPLE_RATE)
                api.transcribe(WavEncoder.base64(wav), "Alfred, WhatsApp").trim().takeIf { it.isNotBlank() }
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) null else throw e
        } catch (e: Exception) {
            Log.w(TAG, "Accurate listening failed, using the on-device text", e)
            null
        }
    }

    private class Reply(val ok: Boolean, val conversationId: String?)

    /** Sends [text] to the backend and speaks the answer as it streams in. */
    private fun reply(backend: BackendRepository, text: String, conversationId: String?, stillWanted: () -> Boolean): Reply {
        val actions = ArrayList<ActionItem>()
        var newConversation = conversationId
        var full = ""
        var problem: String? = null
        val shown = StringBuilder()
        island.heading("ALFRED")
        withVoice { it.beginSpeech() }
        try {
            runBlocking {
                val zone = ZoneId.systemDefault()
                val now = ZonedDateTime.now(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                backend.chatStream(conversationId, text, now, zone.id).collect { ev ->
                    when (ev) {
                        is ChatEvent.Meta -> newConversation = ev.conversationId
                        is ChatEvent.Delta -> {
                            shown.append(ev.text)
                            island.body(shown.toString().trim())
                            withVoice { it.speakMore(ev.text) }
                        }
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
            island.body(problem)
            say(problem, stillWanted)
            return Reply(false, newConversation)
        }
        if (full.isNotBlank()) island.body(full.trim())
        withVoice { it.endSpeech(full) }
        waitUntilSilent(stillWanted, interruptible = true)
        if (actions.isNotEmpty()) handleActions(backend, actions, stillWanted)
        return Reply(true, newConversation)
    }

    /**
     * Does what Alfred decided. With the overlay permission (and so a visible window) Android lets the app start
     * other apps from the background, so it is done now; otherwise each action is left as a notification to tap.
     */
    private fun handleActions(backend: BackendRepository, items: List<ActionItem>, stillWanted: () -> Boolean) {
        if (island.canShow()) {
            val problems = ArrayList<String>()
            runBlocking {
                for (item in items) {
                    val problem = ActionExecutor.run(context, item.name, item.args)
                    runCatching { backend.decide(item.id, if (problem == null) "done" else "failed") }
                    if (problem != null) problems.add(problem)
                }
            }
            if (problems.isEmpty()) {
                island.heading("DONE")
                island.body(items.joinToString("\n") { it.summary })
            } else {
                island.body(problems.first())
                say(problems.first(), stillWanted)
            }
            return
        }
        val prepared = runBlocking { prepareActions(items) }
        if (prepared > 0) say("I have left that on your screen. Tap the notification to confirm.", stillWanted)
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

    /**
     * Waits for the spoken reply to finish so Alfred does not hear himself. When [interruptible], saying the
     * wake phrase or tapping the orb cuts him off.
     */
    private fun waitUntilSilent(stillWanted: () -> Boolean, interruptible: Boolean = false) {
        val start = SystemClock.elapsedRealtime()
        var started = false
        var quiet = 0
        island.interruptRequested = false
        try {
            while (stillWanted() && SystemClock.elapsedRealtime() - start < 120_000) {
                val speaking = voice?.isSpeaking() == true
                if (interruptible) {
                    if (speaking) bargeIn.start()
                    if (island.interruptRequested || bargeIn.heard) {
                        withVoice { it.stopSpeaking() }
                        beep()
                        return
                    }
                }
                if (speaking) {
                    started = true
                    quiet = 0
                } else if (started || SystemClock.elapsedRealtime() - start > 4_000) {
                    quiet++
                    if (quiet >= 3) return
                }
                Thread.sleep(100)
            }
        } finally {
            bargeIn.stop()
        }
    }
}

/** The hands-free switch, and the permission that lets it show text and run actions, shown in Voice Lab. */
@Composable
fun HandsFreePanel() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(HandsFree.isEnabled(ctx)) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }
    val missing = remember(on, tick) { HandsFree.missing(ctx) }
    val overlay = remember(tick) { Settings.canDrawOverlays(ctx) }
    Text("Hands-free", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "After the wake word, talk to Alfred without opening the app: say what you want (you can say it " +
                    "right after the wake word), hear the answer, then say a follow-up within a few seconds or stay " +
                    "quiet to end. Uses the on-device speech recognition from step 1.",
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
            var accurate by remember { mutableStateOf(HandsFree.isAccurate(ctx)) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(
                    checked = accurate,
                    onCheckedChange = {
                        accurate = it
                        HandsFree.setAccurate(ctx, it)
                    },
                )
                Text(
                    if (accurate) "Accurate listening: what you say is also checked by the server (needs internet)"
                    else "Accurate listening off: on-device recognition only",
                )
            }
            if (on && missing != null) {
                Text(
                    "Not ready yet: $missing.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                if (overlay) {
                    "Display over other apps: allowed. You will see what Alfred hears at the top of the screen, and " +
                        "alarms, timers and calls are done straight away."
                } else {
                    "Display over other apps: not allowed. Without it Alfred cannot show what he hears, and alarms, " +
                        "timers and calls become a notification you tap (Android does not let a background service " +
                        "open apps)."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (!overlay) {
                TextButton(
                    onClick = {
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)),
                            )
                        }
                    },
                ) { Text("Allow display over other apps") }
            }
        }
    }
}
