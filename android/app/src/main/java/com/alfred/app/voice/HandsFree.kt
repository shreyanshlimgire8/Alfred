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
import com.alfred.app.access.PhoneControlSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * A conversation without opening Alfred. With live voice switched on it is handled by [LiveSession].
 * Otherwise it listens with the phone's speech service, sends the request to the chat backend and speaks the
 * answer while it is still being written. You can talk over him. It then keeps listening until you say stop,
 * tap outside the sheet, or nothing is said for [IDLE_LIMIT_MS].
 *
 * With the "Display over other apps" permission, requests that open other apps are done straight away; without
 * it each becomes a notification to tap.
 */
class HandsFree(private val context: Context) {
    companion object {
        private const val PREFS = "alfred_wake"
        private const val TAG = "HandsFree"
        private const val CHANNEL_HEARD = "wake_heard"
        private const val RECENT_CONVERSATION_MS = 10 * 60_000L

        /** A safety net only, so a forgotten conversation does not keep the microphone busy all day. */
        private const val IDLE_LIMIT_MS = 10 * 60_000L

        /** Saying just one of these ends the conversation. */
        private val GOODBYE = Regex(
            "(stop|stop listening|cancel|never ?mind|that'?s all|that is all|no thanks|thank you|thanks|bye|goodbye)" +
                "( alfred)?[.!]?",
            RegexOption.IGNORE_CASE,
        )

        /** Said over Alfred, these only make him quiet; he carries on listening. */
        private val HUSH = Regex("(hey )?(stop|wait|alfred|hold on|enough|cancel)( alfred)?[.!]?", RegexOption.IGNORE_CASE)

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("hands_free", true)

        fun setEnabled(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("hands_free", on).apply()
        }

        /** What is missing for hands-free to work, or null if everything it needs is there. */
        fun missing(context: Context): String? =
            if (SessionStore(context).load() == null) "sign in to Alfred" else null

        fun ready(context: Context): Boolean = isEnabled(context) && missing(context) == null

        /** Whether the Mic button inside the app uses the server's speech recognition. */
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

    /** Gets the voice ready before the first wake word. */
    fun warmUp() {
        withVoice {
            it.beginSpeech()
            it.stopSpeaking()
        }
    }

    fun release() = bargeIn.stop()

    private fun beep() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 150)
            main.postDelayed({ tone.release() }, 400)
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
     * heard around the wake word, which live voice sends along; the phone's speech service does not need it.
     */
    fun converse(callerWanted: () -> Boolean, preroll: List<FloatArray> = emptyList(), stillTalking: Boolean = false) {
        island.resetDismissed()
        val stillWanted: () -> Boolean = { callerWanted() && !island.dismissed }
        val store = SessionStore(context)
        val backend = BackendRepository(AuthRepository(store), store)
        val phrase = WakeSettings(context).phrase
        var conversationId = recentConversation()
        var pending: String? = null
        var first = true
        var failures = 0
        var lastHeard = SystemClock.elapsedRealtime()
        island.show("LISTENING")
        if (LiveSession.isEnabled(context)) {
            beep()
            WakeStatus.state = "Live conversation"
            if (LiveSession(context, island, stillWanted).run(preroll)) {
                island.hide(800)
                CrashReporter.clearBreadcrumb(context)
                return
            }
            if (!stillWanted()) return
            island.show("LISTENING")
        }
        try {
            while (stillWanted()) {
                var text = pending
                pending = null
                if (text == null) {
                    WakeStatus.state = "Listening to you"
                    island.heading("LISTENING")
                    island.body("")
                    val result = fast.listen(8_000, stillWanted, { if (first) beep() }, { island.body(it) })
                    if (result is FastListener.Result.Heard) {
                        text = if (first) WakeStrip.strip(result.text, phrase) else result.text
                        failures = 0
                    } else if (result is FastListener.Result.Unavailable) {
                        failures++
                        if (failures >= 4) {
                            say("Speech recognition is not available right now.", stillWanted)
                            break
                        }
                        Thread.sleep(600)
                    }
                    first = false
                }
                if (text.isNullOrBlank()) {
                    if (SystemClock.elapsedRealtime() - lastHeard > IDLE_LIMIT_MS) break
                    continue
                }
                lastHeard = SystemClock.elapsedRealtime()
                if (GOODBYE.matches(text.trim())) break
                island.heading("YOU")
                island.body(text)
                WakeStatus.state = "Alfred is answering"
                val answer = reply(backend, text, conversationId, stillWanted)
                answer.conversationId?.let {
                    conversationId = it
                    remember(it)
                }
                pending = answer.next?.takeUnless { HUSH.matches(it.trim()) }
                lastHeard = SystemClock.elapsedRealtime()
                if (answer.end) break
            }
        } finally {
            bargeIn.stop()
            withVoice { it.stopSpeaking() }
            island.hide(800)
            CrashReporter.clearBreadcrumb(context)
        }
    }

    /** [next] is what you said while talking over him; [end] closes the conversation. */
    private class Reply(val conversationId: String?, val next: String? = null, val end: Boolean = false)

    /** Sends [text] to the backend and speaks the answer as it streams in. */
    private fun reply(backend: BackendRepository, text: String, conversationId: String?, stillWanted: () -> Boolean): Reply {
        val actions = ArrayList<ActionItem>()
        var newConversation = conversationId
        var full = ""
        var problem: String? = null
        val shown = StringBuffer()
        island.heading("ALFRED")
        island.body("")
        island.interruptRequested = false
        withVoice { it.beginSpeech() }
        var listening = false
        fun cut() = bargeIn.interrupted || island.interruptRequested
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
                            if (!cut()) {
                                withVoice { it.speakMore(ev.text) }
                                if (!listening) {
                                    listening = true
                                    bargeIn.start({ shown.toString() }) { withVoice { it.stopSpeaking() } }
                                }
                            }
                        }
                        is ChatEvent.Thought -> Unit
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
            bargeIn.stop()
            withVoice { it.stopSpeaking() }
            island.body(problem)
            say(problem, stillWanted)
            return Reply(newConversation)
        }
        if (full.isNotBlank()) island.body(full.trim())
        if (!cut()) {
            withVoice { it.endSpeech(full) }
            if (!listening) {
                listening = true
                bargeIn.start({ full }) { withVoice { it.stopSpeaking() } }
            }
            waitUntilSilent(stillWanted) { cut() }
        }
        var next: String? = null
        if (bargeIn.interrupted) {
            withVoice { it.stopSpeaking() }
            island.heading("LISTENING")
            next = bargeIn.await()
        } else {
            bargeIn.stop()
            if (island.interruptRequested) {
                withVoice { it.stopSpeaking() }
                beep()
            }
        }
        // Saying stop over him also cancels what he was about to do.
        val cancelled = next?.let { HUSH.matches(it.trim()) || GOODBYE.matches(it.trim()) } == true
        val end = actions.isNotEmpty() && !cancelled && handleActions(backend, actions, stillWanted)
        return Reply(newConversation, next, end)
    }

    /**
     * Does what Alfred decided. Returns true when the conversation should end, which is when an auto chat has
     * taken over the screen.
     */
    private fun handleActions(backend: BackendRepository, items: List<ActionItem>, stillWanted: () -> Boolean): Boolean {
        if (!island.canShow()) {
            val prepared = runBlocking { prepareActions(items) }
            if (prepared > 0) say("I have left that on your screen. Tap the notification to confirm.", stillWanted)
            return false
        }
        // The sheet would be in the way of taps, and those taps would count as tapping outside it.
        island.hide(0)
        val problems = ArrayList<String>()
        runBlocking {
            for (item in items) {
                val problem = ActionExecutor.run(context, item.name, item.args)
                runCatching { backend.decide(item.id, if (problem == null) "done" else "failed") }
                if (problem != null) problems.add(problem)
            }
        }
        if (problems.isEmpty() && items.any { it.summary.contains("Auto chat with", ignoreCase = true) }) return true
        island.show("DONE")
        if (problems.isEmpty()) {
            island.body(items.joinToString("\n") { it.summary })
            Thread.sleep(1_200)
        } else {
            island.body(problems.first())
            say(problems.first(), stillWanted)
        }
        return false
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
        waitUntilSilent(stillWanted) { false }
    }

    /** Waits for the spoken reply to finish, or until [cut] says it was interrupted. */
    private fun waitUntilSilent(stillWanted: () -> Boolean, cut: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        var started = false
        var quiet = 0
        while (stillWanted() && !cut() && SystemClock.elapsedRealtime() - start < 120_000) {
            if (voice?.isSpeaking() == true) {
                started = true
                quiet = 0
            } else if (started || SystemClock.elapsedRealtime() - start > 4_000) {
                quiet++
                if (quiet >= 3) return
            }
            Thread.sleep(100)
        }
    }
}

/** The hands-free settings, shown in Voice Lab. */
@Composable
fun HandsFreePanel() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(HandsFree.isEnabled(ctx)) }
    var confirm by remember { mutableStateOf(PhoneControlSettings(ctx).confirmRisky) }
    var accurate by remember { mutableStateOf(HandsFree.isAccurate(ctx)) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }
    val missing = remember(on, tick) { HandsFree.missing(ctx) }
    val overlay = remember(tick) { Settings.canDrawOverlays(ctx) }

    @Composable
    fun option(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = checked, onCheckedChange = onChange)
            Text(label)
        }
    }

    Text("Hands-free", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "After the wake word, wait for the beep and talk. Alfred keeps listening until you say stop or " +
                    "tap outside the sheet. Speak over him to interrupt.",
                style = MaterialTheme.typography.bodySmall,
            )
            option("Answer out loud after the wake word", on) {
                on = it
                HandsFree.setEnabled(ctx, it)
            }
            option("Ask before calls, messages and risky steps", confirm) {
                confirm = it
                PhoneControlSettings(ctx).confirmRisky = it
            }
            option("Mic button: check speech on the server", accurate) {
                accurate = it
                HandsFree.setAccurate(ctx, it)
            }
            if (on && missing != null) {
                Text(
                    "Not ready yet: $missing.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!overlay) {
                Text(
                    "Allow display over other apps so Alfred can show what he hears and open apps.",
                    style = MaterialTheme.typography.bodySmall,
                )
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
