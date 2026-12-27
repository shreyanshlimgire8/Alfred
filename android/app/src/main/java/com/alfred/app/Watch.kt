package com.alfred.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.service.notification.StatusBarNotification

/**
 * "Watch and act": alerts the owner when a notification holds a phrase they asked about. The phrases are kept
 * with the other remembered facts, as "watch: parcel, out for delivery". Everything happens on the phone.
 */
object Watch {
    private const val CHANNEL = "watch"
    private val seen = LinkedHashMap<String, Long>()

    private fun phrases(): List<String> = ClientHints.memories()
        .filter { it.startsWith("watch:", ignoreCase = true) }
        .flatMap { it.substringAfter(':').split(",") }
        .map { it.trim().trimEnd('.') }
        .filter { it.length > 2 }

    private val DRIVING = Regex("^driving mode( is)? on\\.?$", RegexOption.IGNORE_CASE)

    /** On only for the saved fact itself, not for a routine that mentions driving mode. */
    private fun driving(): Boolean = ClientHints.memories().any { DRIVING.matches(it.trim()) }

    /** While driving, every new message is announced by its sender. The text is not read out. */
    private fun drivingNotice(n: StatusBarNotification, title: String): String? {
        val notification = n.notification
        if (title.isEmpty() || notification.category != Notification.CATEGORY_MESSAGE) return null
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        return if (driving()) "New message from ${title.take(60)}" else null
    }

    private val REMINDER = Regex(
        "^(?:when|if|next time) (.+?) (?:messages|texts)(?: me)?[,:]? remind me (?:to |about )?(.+?)\\.?$",
        RegexOption.IGNORE_CASE,
    )

    /** The name and what to be reminded of, from a fact like "when Mum messages, remind me to ...". */
    fun reminder(fact: String): Pair<String, String>? {
        val (name, what) = REMINDER.find(fact.trim())?.destructured ?: return null
        return name.lowercase().trim() to what.trim()
    }

    /** A reminder waiting for this sender, at most once an hour. */
    private fun dueReminder(context: Context, n: StatusBarNotification, title: String): String? {
        if (n.notification.category != Notification.CATEGORY_MESSAGE) return null
        for ((name, what) in ClientHints.memories().mapNotNull { reminder(it) }) {
            if (!Regex("\\b" + Regex.escape(name) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(title)) continue
            val now = System.currentTimeMillis()
            val key = "reminder|$name|$what"
            if (now - (seen[key] ?: 0L) < 60 * 60_000) continue
            seen[key] = now
            notify(context, "Reminder about $name", what, key.hashCode())
            return "${title.take(60)} messaged. Remember: $what"
        }
        return null
    }

    /** The words to say if [n] matches something watched for, else null. */
    @Synchronized
    fun check(context: Context, n: StatusBarNotification): String? {
        if (n.packageName == context.packageName || n.isOngoing) return null
        val extras = n.notification.extras
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty()
        val both = "$title $text"
        dueReminder(context, n, title)?.let { return it }
        val hit = phrases().firstOrNull {
            Regex("\\b" + Regex.escape(it) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(both)
        } ?: return drivingNotice(n, title)
        val now = System.currentTimeMillis()
        val key = "$hit|$both"
        if (now - (seen[key] ?: 0L) < 10 * 60_000) return null
        seen[key] = now
        if (seen.size > 30) seen.remove(seen.keys.first())
        notify(context, "Alfred is watching: $hit", both.take(200), key.hashCode())
        return "Alert about $hit, from ${title.take(60)}"
    }

    private fun notify(context: Context, title: String, text: String, id: Int) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Watch alerts", NotificationManager.IMPORTANCE_HIGH),
            )
            val notification = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .build()
            manager.notify(id, notification)
        }
    }
}
