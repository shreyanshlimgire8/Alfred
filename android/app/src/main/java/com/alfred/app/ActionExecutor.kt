package com.alfred.app

import android.Manifest
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Runs actions Alfred decided on. There is no approval step; arguments are still checked here even
 * though the server validated them. Contacts are looked up on this phone only.
 */
object ActionExecutor {

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

    /** Android permissions that must be granted before this action can run. */
    fun requiredPermissions(name: String, args: JsonObject): List<String> {
        val perms = mutableListOf<String>()
        if ((name == "call" || name == "send_sms") && args.str("phone_number") == null && args.str("contact_name") != null) {
            perms += Manifest.permission.READ_CONTACTS
        }
        if (name == "call") perms += Manifest.permission.CALL_PHONE
        return perms
    }

    /** Actions that need no contact lookup. */
    private fun simpleIntent(name: String, args: JsonObject): Intent? = when (name) {
        "set_alarm" -> {
            val h = args.int("hour")
            val m = args.int("minute")
            if (h == null || m == null || h !in 0..23 || m !in 0..59) {
                null
            } else {
                Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, h)
                    .putExtra(AlarmClock.EXTRA_MINUTES, m)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, args.str("label") ?: "")
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
        }
        "set_timer" -> {
            val seconds = args.int("seconds")
            if (seconds == null || seconds !in 1..86400) {
                null
            } else {
                Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, args.str("label") ?: "")
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            }
        }
        "open_url" -> {
            val uri = args.str("url")?.let { Uri.parse(it) }
            if (uri == null || (uri.scheme != "https" && uri.scheme != "http")) null else Intent(Intent.ACTION_VIEW, uri)
        }
        "web_search" -> args.str("query")?.let { Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, it) }
        "navigate" -> args.str("destination")?.let {
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(it)))
        }
        "add_calendar_event" -> calendarIntent(args)
        else -> null
    }

    private fun calendarIntent(args: JsonObject): Intent? {
        val title = args.str("title") ?: return null
        val start = args.str("start")?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return null
        val end = args.str("end")?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: start.plusHours(1)
        val zone = ZoneId.systemDefault()
        return Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.Events.EVENT_LOCATION, args.str("location") ?: "")
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.atZone(zone).toInstant().toEpochMilli())
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end.atZone(zone).toInstant().toEpochMilli())
    }

    /** Returns a phone number, or null plus a problem description. */
    private suspend fun resolveNumber(context: Context, args: JsonObject): Pair<String?, String?> =
        withContext(Dispatchers.IO) {
            val direct = args.str("phone_number")
            if (direct != null) return@withContext direct.filter { it.isDigit() || it == '+' } to null

            val name = args.str("contact_name") ?: return@withContext null to "No contact or number was given."
            if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                return@withContext null to "I need contacts permission to find \"$name\"."
            }

            val byName = LinkedHashMap<String, MutableList<String>>()
            context.contentResolver.query(
                Phone.CONTENT_URI,
                arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
                "${Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$name%"),
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val display = c.getString(0) ?: continue
                    val number = c.getString(1) ?: continue
                    byName.getOrPut(display) { mutableListOf() }.add(number)
                }
            }

            if (byName.isEmpty()) return@withContext null to "No contact matches \"$name\"."
            val exact = byName.keys.filter { it.equals(name, ignoreCase = true) }
            val chosen = when {
                exact.size == 1 -> exact[0]
                byName.size == 1 -> byName.keys.first()
                else -> return@withContext null to
                    "Several contacts match \"$name\": ${byName.keys.take(4).joinToString(", ")}."
            }
            byName.getValue(chosen).first().filter { it.isDigit() || it == '+' } to null
        }

    /**
     * The intent that carries out [name], or null plus a short description of what is wrong. Used both to run
     * an action at once and to prepare one that must wait for a tap (Android does not let a background
     * service open other apps).
     */
    suspend fun intentFor(context: Context, name: String, args: JsonObject): Pair<Intent?, String?> {
        val intent: Intent = if (name == "call" || name == "send_sms") {
            val (number, problem) = resolveNumber(context, args)
            if (number.isNullOrEmpty()) return null to (problem ?: "I could not find a number.")
            if (name == "call") {
                Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
            } else {
                val body = args.str("message") ?: return null to "There was no message to send."
                Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).putExtra("sms_body", body)
            }
        } else {
            simpleIntent(name, args) ?: return null to "That request was not valid, so nothing was done."
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent to null
    }

    /** Returns null on success, or a short description of what went wrong. */
    suspend fun run(context: Context, name: String, args: JsonObject): String? {
        val (intent, problem) = intentFor(context, name, args)
        if (intent == null) return problem ?: "That request was not valid, so nothing was done."
        return try {
            context.startActivity(intent)
            null
        } catch (e: ActivityNotFoundException) {
            "No app on this phone can do that."
        } catch (e: SecurityException) {
            "Android blocked that action. Check Alfred's permissions."
        }
    }
}
