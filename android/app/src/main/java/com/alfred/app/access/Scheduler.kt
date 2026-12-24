package com.alfred.app.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.alfred.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Keeps a phone task for later, using an exact alarm. Lost if the phone restarts before then. */
object Scheduler {
    const val EXTRA_GOAL = "goal"

    fun schedule(context: Context, date: String, time: String, goal: String): AgentResult {
        val at = runCatching {
            LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(time.padStart(5, '0')))
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull() ?: return AgentResult(false, "I could not understand that time.", 0)
        if (at <= System.currentTimeMillis()) return AgentResult(false, "That time has already passed.", 0)
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) {
            return AgentResult(false, "Allow Alarms and reminders for Alfred in Android settings, then ask again.", 0)
        }
        val code = (at / 1000).toInt() xor goal.hashCode()
        val fire = PendingIntent.getBroadcast(
            context, code, Intent(context, ScheduledTaskReceiver::class.java).putExtra(EXTRA_GOAL, goal),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val show = PendingIntent.getActivity(
            context, code, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), fire)
        return AgentResult(true, "Scheduled.", 0)
    }
}

/** Wakes the screen at the set time, does the task, says how it went and locks the screen again. */
class ScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val goal = intent.getStringExtra(Scheduler.EXTRA_GOAL) ?: return
        val app = context.applicationContext
        val power = app.getSystemService(PowerManager::class.java)
        val wasOff = !power.isInteractive
        @Suppress("DEPRECATION")
        val wake = power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "alfred:scheduled",
        )
        wake.acquire(5 * 60_000L)
        CoroutineScope(Dispatchers.Default).launch {
            try {
                delay(1_000)
                val service = AlfredAccessibilityService.instance
                val keyguard = app.getSystemService(KeyguardManager::class.java)
                val problem = if (service == null) {
                    "Phone control was off."
                } else if (keyguard.isDeviceSecure && keyguard.isKeyguardLocked) {
                    "The phone was locked with a PIN or pattern."
                } else {
                    if (keyguard.isKeyguardLocked) swipeUp(service)
                    val result = PhoneControl.runTask(app, goal)
                    if (result.success) null else result.message
                }
                report(app, goal, problem)
                if (wasOff && service != null && Build.VERSION.SDK_INT >= 28) {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                }
            } finally {
                if (wake.isHeld) wake.release()
            }
        }
    }

    private suspend fun swipeUp(service: AlfredAccessibilityService) {
        val size = service.resources.displayMetrics
        val path = Path().apply {
            moveTo(size.widthPixels / 2f, size.heightPixels * 0.85f)
            lineTo(size.widthPixels / 2f, size.heightPixels * 0.2f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
            .build()
        service.dispatchGesture(gesture, null, null)
        delay(1_000)
    }

    private fun report(context: Context, goal: String, problem: String?) {
        val notes = context.getSystemService(NotificationManager::class.java)
        notes.createNotificationChannel(
            NotificationChannel("scheduled", "Scheduled tasks", NotificationManager.IMPORTANCE_HIGH),
        )
        val text = if (problem == null) goal else "$problem Task: $goal"
        val note = NotificationCompat.Builder(context, "scheduled")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (problem == null) "Alfred did your scheduled task" else "Scheduled task failed")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        runCatching { notes.notify(goal.hashCode(), note) }
    }
}
