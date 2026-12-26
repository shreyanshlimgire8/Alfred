package com.alfred.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import com.alfred.app.access.PhoneControlSettings
import com.alfred.app.voice.HandsFree
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Routines and triggers the owner sets up by message. They are kept with the remembered facts:
 * "every 07:00 weekdays: brief me", "when charging: ...", "when bluetooth My Car: ...". Only these saved
 * lines start anything; notifications and messages from others never do.
 */
object Automation {
    const val EXTRA_RULE = "rule"
    private const val CHANNEL = "routines"
    private val TIME = Regex("^every (\\d{1,2}:\\d{2}) ([a-z, ]+?)\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val WHEN = Regex("^when (charging|unplugged|bluetooth [^:]+?)\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val SETTING = Regex("^setting:\\s*([a-z ]+?)\\s+(on|off)$", RegexOption.IGNORE_CASE)
    private val lastRun = HashMap<String, Long>()
    private var voice: TextToSpeech? = null

    data class Timed(val time: LocalTime, val days: Set<DayOfWeek>, val request: String)

    fun parseTimed(rule: String): Timed? {
        val (time, days, request) = TIME.find(rule.trim())?.destructured ?: return null
        val at = runCatching { LocalTime.parse(time.padStart(5, '0')) }.getOrNull() ?: return null
        val words = days.lowercase().split(',', ' ').filter { it.isNotBlank() && it != "and" }
        val set = HashSet<DayOfWeek>()
        for (word in words) {
            when (word) {
                "daily", "day" -> set.addAll(DayOfWeek.values())
                "weekdays", "weekday" -> set.addAll(DayOfWeek.values().filter { it.value <= 5 })
                "weekends", "weekend" -> set.addAll(listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
                else -> set.add(DayOfWeek.values().firstOrNull { it.name.lowercase().startsWith(word.take(3)) } ?: return null)
            }
        }
        return if (set.isEmpty()) null else Timed(at, set, request.trim())
    }

    fun next(rule: Timed, after: LocalDateTime): LocalDateTime =
        (0L..7L).map { after.toLocalDate().plusDays(it).atTime(rule.time) }
            .first { it.isAfter(after) && it.dayOfWeek in rule.days }

    private fun pending(context: Context, rule: String) = PendingIntent.getBroadcast(
        context, rule.hashCode(), Intent(context, RoutineReceiver::class.java).putExtra(EXTRA_RULE, rule),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Sets an alarm for the next run of every timed rule and removes the alarms of deleted ones. */
    @Synchronized
    fun sync(context: Context) {
        val store = context.getSharedPreferences("automation", Context.MODE_PRIVATE)
        val alarms = context.getSystemService(AlarmManager::class.java)
        val rules = ClientHints.memories().filter { parseTimed(it) != null }.toSet()
        store.getStringSet("armed", emptySet()).orEmpty().filter { it !in rules }.forEach {
            alarms.cancel(pending(context, it))
        }
        if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) return
        rules.forEach { rule ->
            val timed = parseTimed(rule) ?: return@forEach
            val at = next(timed, LocalDateTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context, rule))
        }
        store.edit().putStringSet("armed", rules).apply()
    }

    /** Applies "setting: calendar on" lines, then forgets them. Confirmations can only be switched on. */
    fun applySettings(context: Context) {
        ClientHints.memories().forEach { line ->
            val (name, state) = SETTING.find(line.trim().trimEnd('.'))?.destructured ?: return@forEach
            val on = state.equals("on", ignoreCase = true)
            ClientHints.forget(line)
            when (name.lowercase().trim()) {
                "calendar" -> {
                    PhoneContext.set(context, "calendar", on)
                    if (on && context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
                        askForAccess(context, "Allow Calendar for Alfred")
                    }
                }
                "notifications" -> {
                    PhoneContext.set(context, "notifications", on)
                    if (on && !PhoneContext.hasNotificationAccess(context)) {
                        val open = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        val tap = PendingIntent.getActivity(context, 8, open, PendingIntent.FLAG_IMMUTABLE)
                        notify(context, "Allow notification access", "Tap, then switch Alfred on.", tap)
                    }
                }
                "screen help" -> PhoneContext.set(context, "screen", on)
                "hands free" -> HandsFree.setEnabled(context, on)
                "ask before acting" -> if (on) PhoneControlSettings(context).confirmRisky = true
                else -> notify(context, "Alfred", "I have no setting called $name.")
            }
        }
        ClientHints.memories().filter { it.startsWith("announce:", ignoreCase = true) }.forEach { line ->
            val names = line.substringAfter(':').trim().trimEnd('.')
            PhoneContext.setAnnounce(context, if (names.equals("nobody", ignoreCase = true)) "" else names)
            ClientHints.forget(line)
        }
    }

    private fun askForAccess(context: Context, title: String) {
        val open = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
        val tap = PendingIntent.getActivity(context, 7, open, PendingIntent.FLAG_IMMUTABLE)
        notify(context, title, "Tap, then open Permissions.", tap)
    }

    private fun notify(context: Context, title: String, text: String, tap: PendingIntent? = null) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Routines", NotificationManager.IMPORTANCE_HIGH),
            )
            val note = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
            manager.notify((title + text).hashCode(), note)
        }
    }

    /** Runs the rules that match a trigger such as "charging", at most once in ten minutes each. */
    fun trigger(context: Context, event: String) {
        ClientHints.memories().forEach { line ->
            val (on, request) = WHEN.find(line.trim())?.destructured ?: return@forEach
            if (!on.trim().equals(event, ignoreCase = true)) return@forEach
            val now = System.currentTimeMillis()
            if (now - (lastRun[line] ?: 0L) < 10 * 60_000) return@forEach
            lastRun[line] = now
            run(context, request.trim())
        }
    }

    /** Sends [request] to Alfred as if typed, does what he decides and shows and speaks the answer. */
    fun run(context: Context, request: String) {
        val app = context.applicationContext
        val wake = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alfred:routine")
        wake.acquire(3 * 60_000L)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = SessionStore(app)
                val backend = BackendRepository(AuthRepository(store), store)
                val zone = ZoneId.systemDefault()
                val now = ZonedDateTime.now(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                val actions = ArrayList<ActionItem>()
                val reply = StringBuilder()
                backend.chatStream(null, request, now, zone.id).collect { event ->
                    when (event) {
                        is ChatEvent.Delta -> reply.append(event.text)
                        is ChatEvent.Action -> actions.add(event.item)
                        is ChatEvent.Failure -> reply.append(event.detail)
                        else -> Unit
                    }
                }
                for (item in actions) {
                    val problem = ActionExecutor.run(app, item.name, item.args)
                    runCatching { backend.decide(item.id, if (problem == null) "done" else "failed") }
                    reply.append("\n").append(problem ?: item.summary)
                }
                val answer = reply.toString().trim().ifEmpty { "Done." }
                notify(app, request.take(60), answer)
                speak(app, answer)
            } catch (e: Exception) {
                notify(app, "Routine failed: ${request.take(40)}", e.message ?: "No connection.")
            } finally {
                if (wake.isHeld) wake.release()
            }
        }
    }

    private fun speak(context: Context, text: String) {
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || audio.mode != AudioManager.MODE_NORMAL) return
        val words = text.replace("*", "").replace("#", "").take(1500)
        val ready = voice
        if (ready != null) {
            ready.speak(words, TextToSpeech.QUEUE_ADD, null, "routine")
        } else {
            voice = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) voice?.speak(words, TextToSpeech.QUEUE_ADD, null, "routine")
            }
        }
    }
}

/** A timed routine is due. */
class RoutineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val rule = intent.getStringExtra(Automation.EXTRA_RULE) ?: return
        ClientHints.init(context)
        if (rule !in ClientHints.memories()) return
        Automation.parseTimed(rule)?.let { Automation.run(context, it.request) }
        Automation.sync(context.applicationContext)
    }
}

/** Alarms are lost on a restart, so starting the app's process sets them again. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}

private class Triggers : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> Automation.trigger(context, "charging")
            Intent.ACTION_POWER_DISCONNECTED -> Automation.trigger(context, "unplugged")
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                val name = runCatching { device?.name }.getOrNull() ?: return
                Automation.trigger(context, "bluetooth $name")
            }
        }
    }
}

/** Runs when Alfred's process starts: listens for triggers and for new or removed rules. Holds no data. */
class AutomationStarter : ContentProvider() {
    private var watcher: SharedPreferences.OnSharedPreferenceChangeListener? = null

    override fun onCreate(): Boolean {
        val app = context?.applicationContext ?: return false
        runCatching {
            ClientHints.init(app)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == "memory") {
                    Automation.applySettings(app)
                    Automation.sync(app)
                }
            }
            watcher = listener
            app.getSharedPreferences("alfred_hints", Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(listener)
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            }
            ContextCompat.registerReceiver(app, Triggers(), filter, ContextCompat.RECEIVER_EXPORTED)
            Automation.sync(app)
        }
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0
}
