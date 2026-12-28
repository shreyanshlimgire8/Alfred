package com.alfred.app

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.provider.AlarmClock
import android.view.KeyEvent
import com.alfred.app.access.AlfredAccessibilityService
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Simple commands done on the phone at once, with no AI and no internet. A message is handled here only when
 * every part of it is understood; anything else goes to Alfred as before.
 */
object InstantCommands {
    sealed interface Command {
        data class Torch(val on: Boolean) : Command
        data class Volume(val direction: Int) : Command
        data class Media(val key: Int) : Command
        data class Timer(val seconds: Int) : Command
        data class Alarm(val hour: Int, val minute: Int) : Command
        data class Open(val app: String) : Command
        data object Time : Command
        data object Date : Command
        data object Battery : Command
    }

    private val SPLIT = Regex("\\s*(?:,|\\band then\\b|\\bthen\\b|\\band\\b)\\s*")
    private val TORCH = Regex("(?:(?:turn|switch) (on|off) (?:the )?(?:torch|flashlight)|(?:torch|flashlight) (on|off|jalao|band karo))")
    private val VOLUME_UP = Regex("(?:volume up|(?:increase|raise) (?:the )?volume)")
    private val VOLUME_DOWN = Regex("(?:volume down|(?:decrease|lower|reduce) (?:the )?volume)")
    private val TIMER = Regex("(?:set |start )?(?:a |an )?timer (?:for |of )?(\\d{1,3}) (second|minute|hour)s?")
    private val ALARM = Regex("(?:set |wake me (?:up )?)(?:an? )?(?:alarm )?(?:for |at )(\\d{1,2})(?::(\\d{2}))? ?(am|pm)?")
    private val OPEN = Regex("(?:open (.+)|(.+) (?:kholo|khol do|chalu karo))")

    private fun one(text: String): Command? {
        TORCH.matchEntire(text)?.let { m -> return Command.Torch((m.groupValues[1] + m.groupValues[2]) in setOf("on", "jalao")) }
        if (VOLUME_UP.matches(text)) return Command.Volume(AudioManager.ADJUST_RAISE)
        if (VOLUME_DOWN.matches(text)) return Command.Volume(AudioManager.ADJUST_LOWER)
        when (text) {
            "mute" -> return Command.Volume(AudioManager.ADJUST_MUTE)
            "unmute" -> return Command.Volume(AudioManager.ADJUST_UNMUTE)
            "pause", "pause music", "pause the music", "pause the song" -> return Command.Media(KeyEvent.KEYCODE_MEDIA_PAUSE)
            "resume", "resume music", "play music", "play the music" -> return Command.Media(KeyEvent.KEYCODE_MEDIA_PLAY)
            "next song", "next track" -> return Command.Media(KeyEvent.KEYCODE_MEDIA_NEXT)
            "previous song", "previous track" -> return Command.Media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "what time is it", "what's the time", "what is the time" -> return Command.Time
            "what's the date", "what is the date", "what's today's date" -> return Command.Date
            "battery level", "what's my battery", "how much battery is left" -> return Command.Battery
        }
        TIMER.matchEntire(text)?.let { m ->
            val unit = when (m.groupValues[2]) {
                "hour" -> 3600
                "minute" -> 60
                else -> 1
            }
            val seconds = m.groupValues[1].toInt() * unit
            return if (seconds in 1..86_400) Command.Timer(seconds) else null
        }
        ALARM.matchEntire(text)?.let { m ->
            var hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].ifEmpty { "0" }.toInt()
            val half = m.groupValues[3]
            // "7" alone could be morning or evening, so the AI handles it.
            if (half.isEmpty() && (m.groupValues[2].isEmpty() || hour < 13)) return null
            if (half.isNotEmpty()) {
                if (hour !in 1..12) return null
                hour = hour % 12 + if (half == "pm") 12 else 0
            }
            return if (hour in 0..23 && minute in 0..59) Command.Alarm(hour, minute) else null
        }
        OPEN.matchEntire(text)?.let { m -> return Command.Open((m.groupValues[1] + m.groupValues[2]).trim()) }
        return null
    }

    /** The commands in [message], or null when any part needs the AI. */
    fun parse(message: String): List<Command>? {
        val text = message.lowercase(Locale.ENGLISH).replace('\u2019', '\'')
            .replace("a.m.", "am").replace("p.m.", "pm").trim().trimEnd('.', '!', '?')
            .removePrefix("please ").removeSuffix(" please")
        if (text.isEmpty() || text.length > 120) return null
        val commands = text.split(SPLIT).filter { it.isNotBlank() }.map { one(it) ?: return null }
        return commands.ifEmpty { null }
    }

    private fun appIntent(context: Context, name: String): Intent? {
        val manager = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val installed = manager.queryIntentActivities(main, 0)
            .map { AppMatcher.App(it.loadLabel(manager).toString(), it.activityInfo.packageName) }
        val app = AppMatcher.match(name, installed) ?: return null
        return manager.getLaunchIntentForPackage(app.packageName)
    }

    private fun start(context: Context, intent: Intent) =
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun run(context: Context, command: Command): String = when (command) {
        is Command.Torch -> {
            val cameras = context.getSystemService(CameraManager::class.java)
            val id = cameras.cameraIdList.first {
                cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cameras.setTorchMode(id, command.on)
            if (command.on) "Torch on." else "Torch off."
        }
        is Command.Volume -> {
            context.getSystemService(AudioManager::class.java)
                .adjustStreamVolume(AudioManager.STREAM_MUSIC, command.direction, AudioManager.FLAG_SHOW_UI)
            "Volume changed."
        }
        is Command.Media -> {
            val audio = context.getSystemService(AudioManager::class.java)
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, command.key))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, command.key))
            "Done."
        }
        is Command.Timer -> {
            start(
                context,
                Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, command.seconds)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
            )
            "Timer set."
        }
        is Command.Alarm -> {
            start(
                context,
                Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, command.hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, command.minute)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
            )
            "Alarm set for %02d:%02d.".format(command.hour, command.minute)
        }
        is Command.Open -> {
            start(context, appIntent(context, command.app) ?: error("no app"))
            "Opening ${command.app}."
        }
        Command.Time -> "It is " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("h:mm a")) + "."
        Command.Date -> "It is " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM")) + "."
        Command.Battery -> {
            val battery = context.getSystemService(BatteryManager::class.java)
            "Battery is at ${battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} percent."
        }
    }

    /** Does the commands in [message] and says what happened, or null to leave the message to the AI. */
    fun reply(message: String): String? {
        Guide.task(message)?.let { task ->
            val service = AlfredAccessibilityService.instance ?: return null
            Guide.start(service, task)
            return "Follow the highlight. Tap the banner to stop."
        }
        val commands = parse(message) ?: return null
        val context: Context = AlfredAccessibilityService.instance ?: AlfredNotificationService.instance ?: return null
        // An app that is not installed by that name may still be something the AI understands.
        val unknown = commands.any { it is Command.Open && runCatching { appIntent(context, it.app) }.getOrNull() == null }
        if (unknown) return null
        return commands.joinToString(" ") { runCatching { run(context, it) }.getOrDefault("One step did not work.") }
    }
}
