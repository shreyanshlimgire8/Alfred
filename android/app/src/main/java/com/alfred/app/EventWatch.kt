package com.alfred.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Each morning, looks three days ahead in the calendar for birthdays and exams and says so. */
object EventWatch {
    fun schedule(context: Context) {
        runCatching {
            val morning = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 8)
                set(Calendar.MINUTE, 0)
                if (timeInMillis < System.currentTimeMillis()) add(Calendar.DAY_OF_MONTH, 1)
            }
            val pending = PendingIntent.getBroadcast(
                context, 41, Intent(context, EventReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            context.getSystemService(AlarmManager::class.java)
                .setInexactRepeating(AlarmManager.RTC_WAKEUP, morning.timeInMillis, AlarmManager.INTERVAL_DAY, pending)
        }
    }
}

class EventReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return
        runCatching {
            val now = System.currentTimeMillis()
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, now)
                ContentUris.appendId(it, now + 3L * 24 * 60 * 60 * 1000)
            }.build()
            val found = LinkedHashSet<String>()
            val words = Regex("(?i)birthday|bday|exam|jee")
            context.contentResolver.query(
                uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN), null, null,
                CalendarContract.Instances.BEGIN + " ASC",
            )?.use {
                while (it.moveToNext()) {
                    val title = it.getString(0) ?: continue
                    if (words.containsMatchIn(title)) {
                        found.add(SimpleDateFormat("EEE d MMM", Locale.ENGLISH).format(Date(it.getLong(1))) + ": " + title)
                    }
                }
            }
            if (found.isEmpty()) return
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel("events", "Coming up", NotificationManager.IMPORTANCE_DEFAULT),
            )
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
            val list = found.take(5).joinToString("\n")
            manager.notify(
                41,
                Notification.Builder(context, "events")
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle("Coming up")
                    .setContentText(found.first())
                    .setStyle(Notification.BigTextStyle().bigText(list))
                    .setContentIntent(open?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE) })
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}
