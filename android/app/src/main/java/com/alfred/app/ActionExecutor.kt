package com.alfred.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.app.SearchManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Turns an approved action into an Android intent. Arguments are checked again here even though
 * the server already validated them. Nothing runs until the user taps Approve.
 */
object ActionExecutor {

    fun intentFor(name: String, args: JsonObject): Intent? {
        fun str(key: String): String? = args[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        fun int(key: String): Int? = args[key]?.jsonPrimitive?.intOrNull

        return when (name) {
            "set_alarm" -> {
                val h = int("hour") ?: return null
                val m = int("minute") ?: return null
                if (h !in 0..23 || m !in 0..59) return null
                Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, h)
                    .putExtra(AlarmClock.EXTRA_MINUTES, m)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, str("label") ?: "")
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
            "set_timer" -> {
                val seconds = int("seconds") ?: return null
                if (seconds !in 1..86400) return null
                Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, str("label") ?: "")
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
            "dial" -> {
                val number = str("phone_number") ?: return null
                Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
            }
            "send_sms" -> {
                val number = str("phone_number") ?: return null
                val body = str("message") ?: return null
                Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))
                    .putExtra("sms_body", body)
            }
            "open_url" -> {
                val url = str("url") ?: return null
                val uri = Uri.parse(url)
                if (uri.scheme != "https" && uri.scheme != "http") return null
                Intent(Intent.ACTION_VIEW, uri)
            }
            "web_search" -> {
                val query = str("query") ?: return null
                Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query)
            }
            "navigate" -> {
                val dest = str("destination") ?: return null
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(dest)))
            }
            "add_calendar_event" -> {
                val title = str("title") ?: return null
                val start = runCatching { LocalDateTime.parse(str("start") ?: return null) }.getOrNull() ?: return null
                val end = str("end")?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: start.plusHours(1)
                val zone = ZoneId.systemDefault()
                Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, title)
                    .putExtra(CalendarContract.Events.EVENT_LOCATION, str("location") ?: "")
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.atZone(zone).toInstant().toEpochMilli())
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end.atZone(zone).toInstant().toEpochMilli())
            }
            else -> null
        }
    }

    /** Returns null on success, or a short problem description. */
    fun run(context: Context, name: String, args: JsonObject): String? {
        val intent = intentFor(name, args) ?: return "Alfred proposed something invalid, so nothing was done."
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            null
        } catch (e: ActivityNotFoundException) {
            "No app on this phone can do that."
        } catch (e: SecurityException) {
            "Android blocked that action."
        }
    }
}
