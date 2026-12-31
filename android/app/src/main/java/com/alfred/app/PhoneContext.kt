package com.alfred.app

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.Notification
import android.media.AudioManager
import android.provider.CalendarContract
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.alfred.app.access.AccessibilityScreen
import com.alfred.app.access.AlfredAccessibilityService
import com.alfred.app.access.AppLauncher
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Lets Android hand Alfred the notifications now showing, once the owner allows it. */
class AlfredNotificationService : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
        ClientHints.init(applicationContext)
    }

    override fun onListenerDisconnected() {
        instance = null
        voice?.shutdown()
        voice = null
    }

    private var voice: TextToSpeech? = null
    private var lastSaid = ""
    private var lastAt = 0L

    /** Says who a new message is from, only for the names the owner listed. The text is not read out. */
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        Watch.check(this, n)?.let {
            announce(it, it)
            return
        }
        val names = PhoneContext.announceNames(this)
        if (names.isEmpty() || n.packageName == packageName || n.isOngoing) return
        if (n.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val title = n.notification.extras.getCharSequence("android.title")?.toString().orEmpty()
        if (names.none { Regex("\\b" + Regex.escape(it) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(title) }) return
        announce("New message from ${title.take(60)}", title)
    }

    /** Stays quiet on silent or during a call, and does not repeat itself within a minute. */
    private fun announce(words: String, key: String) {
        val audio = getSystemService(AudioManager::class.java)
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || audio.mode != AudioManager.MODE_NORMAL) return
        val now = System.currentTimeMillis()
        if (key == lastSaid && now - lastAt < 60_000) return
        lastSaid = key
        lastAt = now
        val ready = voice
        if (ready != null) {
            ready.speak(words, TextToSpeech.QUEUE_ADD, null, "announce")
        } else {
            voice = TextToSpeech(applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) voice?.speak(words, TextToSpeech.QUEUE_ADD, null, "announce")
            }
        }
    }

    companion object {
        @Volatile var instance: AlfredNotificationService? = null
    }
}

/**
 * Calendar events and notifications, added to a chat message only when it asks about them and the matching
 * switch is on.
 */
object PhoneContext {
    private const val MAX_CHARS = 1800
    private val CALENDAR = Regex("\\b(calendar|schedule|meetings?|appointments?|agenda)\\b", RegexOption.IGNORE_CASE)
    private val NOTIFICATIONS = Regex("\\b(notifications?|unread|what did i miss)\\b", RegexOption.IGNORE_CASE)
    private val SECRET = Regex("\\b(otp|password|passcode|verification|cvv|pin)\\b|\\bcode\\b.*\\d{4}|\\d{4}.*\\bcode\\b", RegexOption.IGNORE_CASE)

    private val BRIEFING = Regex("\\b(good morning|brief me|briefing)\\b", RegexOption.IGNORE_CASE)
    private val SCREEN = Regex(
        "\\b(on (my|the|this) screen|this screen|reply to this|what does this (mean|say)|summari[sz]e this)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val SETUP = Regex(
        "\\b(every|each) (day|weekday|weekend|morning|afternoon|evening|night|week|monday|tuesday|wednesday|" +
            "thursday|friday|saturday|sunday)s?\\b|\\bdaily\\b(?! briefing)|\\bwhenever\\b|" +
            "\\bwhen i (plug|unplug|connect|say)\\b|\\b(remember|forget|routines?)\\b|\\b(turn|switch) (on|off)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** A message that sets something up must be able to save it, so no phone data goes with it. */
    fun isSetup(message: String): Boolean = SETUP.containsMatchIn(message)

    @Volatile private var app: Context? = null

    fun announceNames(context: Context): List<String> =
        prefs(context).getString("announce", null).orEmpty().split(",").map { it.trim() }.filter { it.length > 1 }

    fun init(context: Context) {
        app = context.applicationContext
    }

    private fun prefs(context: Context) = context.getSharedPreferences("phone_context", Context.MODE_PRIVATE)

    fun isOn(context: Context, key: String): Boolean = prefs(context).getBoolean(key, false)

    fun set(context: Context, key: String, on: Boolean) = prefs(context).edit().putBoolean(key, on).apply()

    fun setAnnounce(context: Context, names: String) = prefs(context).edit().putString("announce", names).apply()

    /** The text to send with [message], and whether it holds notifications (which other people write). */
    fun forMessage(message: String): Pair<String, Boolean> {
        val context = app ?: return "" to false
        if (isSetup(message)) return "" to false
        val parts = ArrayList<String>()
        var untrusted = false
        val briefing = BRIEFING.containsMatchIn(message)
        // The server looks for this marker at the very start.
        if (briefing) parts.add("[briefing]")
        if (SCREEN.containsMatchIn(message) && isOn(context, "screen")) {
            screen(context)?.let {
                parts.add("What is on the phone's screen:\n$it")
                untrusted = true
            }
        }
        if ((briefing || NOTIFICATIONS.containsMatchIn(message)) && isOn(context, "notifications")) {
            parts.add("Notifications now showing on the phone:\n" + notifications(context))
            untrusted = true
        }
        if ((briefing || CALENDAR.containsMatchIn(message)) && isOn(context, "calendar")) {
            parts.add("Calendar for the next 7 days:\n" + calendar(context))
        }
        val phone = parts.joinToString("\n\n").take(MAX_CHARS)
        // Imported chats hold other people's words, so a question that uses them may not run actions.
        val memory = ChatMemory.context(context, message)
        return listOf(phone, memory).filter { it.isNotEmpty() }.joinToString("\n\n") to (untrusted || memory.isNotEmpty())
    }

    /** The other app's screen as text, or null when there is none to read. */
    private fun screen(context: Context): String? {
        val service = AlfredAccessibilityService.instance ?: return null
        val front = service.rootInActiveWindow?.packageName?.toString()
        if (front == null || front == context.packageName) return null
        val view = runBlocking { AccessibilityScreen(service, AppLauncher(context, service)).read() }
        return view.text.take(1200).ifBlank { null }
    }

    private fun notifications(context: Context): String {
        val service = AlfredNotificationService.instance
            ?: return "Not available: notification access is off."
        val lines = runCatching {
            service.activeNotifications.orEmpty()
                // Music and video players are not news.
                .filter {
                    it.packageName != context.packageName && !it.isOngoing &&
                        !it.notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) &&
                        it.notification.category != Notification.CATEGORY_TRANSPORT
                }
                .sortedByDescending { it.postTime }
                .mapNotNull { n ->
                    val extras = n.notification.extras
                    val title = extras.getCharSequence("android.title")?.toString().orEmpty()
                    val text = extras.getCharSequence("android.text")?.toString().orEmpty()
                    val line = "$title: $text".replace('\n', ' ').trim()
                    if ((title.isEmpty() && text.isEmpty()) || SECRET.containsMatchIn(line)) return@mapNotNull null
                    val label = runCatching {
                        val pm = context.packageManager
                        pm.getApplicationLabel(pm.getApplicationInfo(n.packageName, 0)).toString()
                    }.getOrDefault(n.packageName)
                    "- $label, ${line.take(140)}"
                }
                .distinct()
                .take(12)
        }.getOrDefault(emptyList())
        return if (lines.isEmpty()) "None." else lines.joinToString("\n")
    }

    private fun calendar(context: Context): String {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "Not available: calendar permission is off."
        }
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now)
            ContentUris.appendId(it, now + 7L * 24 * 60 * 60 * 1000)
        }.build()
        val lines = ArrayList<String>()
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.ALL_DAY,
                ),
                null,
                null,
                CalendarContract.Instances.BEGIN + " ASC",
            )?.use { c ->
                while (c.moveToNext() && lines.size < 20) {
                    val title = c.getString(0)?.replace('\n', ' ')?.take(60) ?: "Untitled"
                    val allDay = c.getInt(2) == 1
                    // All-day events are stored as UTC dates.
                    val zone = if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()
                    val pattern = if (allDay) "EEE d MMM, 'all day'" else "EEE d MMM, h:mm a"
                    val time = Instant.ofEpochMilli(c.getLong(1)).atZone(zone)
                        .format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH))
                    lines.add("- $time: $title")
                }
            }
        }.onFailure { return "Not available: the calendar could not be read." }
        return if (lines.isEmpty()) "Nothing scheduled." else lines.joinToString("\n")
    }

    fun openNotificationAccess(context: Context) {
        runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    }

    fun hasNotificationAccess(context: Context): Boolean {
        val name = ComponentName(context, AlfredNotificationService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        return enabled?.split(":")?.contains(name) == true
    }
}

@Composable
fun PhoneContextSection() {
    val context = LocalContext.current
    var calendar by remember { mutableStateOf(PhoneContext.isOn(context, "calendar")) }
    var notifications by remember { mutableStateOf(PhoneContext.isOn(context, "notifications")) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        calendar = ok
        PhoneContext.set(context, "calendar", ok)
    }
    var screen by remember { mutableStateOf(PhoneContext.isOn(context, "screen")) }
    var names by remember { mutableStateOf(PhoneContext.announceNames(context).joinToString(", ")) }
    Section("CALENDAR AND NOTIFICATIONS") {
        Line("Help with what's on screen", "Sends the screen's text to the AI when you ask about it") {
            Switch(checked = screen, onCheckedChange = { screen = it; PhoneContext.set(context, "screen", it) })
        }
        Line("Announce messages from", "Names separated by commas. Needs notification access.") {}
        OutlinedTextField(
            value = names,
            onValueChange = {
                names = it.take(200)
                PhoneContext.setAnnounce(context, names)
            },
            placeholder = { Text("e.g. Mum, Raj") },
        )
        Line("Notification access", "Needed to read or announce notifications") {
            TextButton(onClick = { PhoneContext.openNotificationAccess(context) }) { Text("Open") }
        }
        Line("Read my calendar", "Sent to the AI only when you ask about your calendar or meetings") {
            Switch(
                checked = calendar,
                onCheckedChange = { on ->
                    if (on) {
                        permission.launch(Manifest.permission.READ_CALENDAR)
                    } else {
                        calendar = false
                        PhoneContext.set(context, "calendar", false)
                    }
                },
            )
        }
        Line("Read my notifications", "Sent to the AI, message text included, only when you ask about notifications") {
            Switch(
                checked = notifications,
                onCheckedChange = { on ->
                    notifications = on
                    PhoneContext.set(context, "notifications", on)
                    if (on && !PhoneContext.hasNotificationAccess(context)) PhoneContext.openNotificationAccess(context)
                },
            )
        }
    }
}
