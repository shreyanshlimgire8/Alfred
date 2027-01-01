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
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import com.alfred.app.access.AlfredAccessibilityService
import com.alfred.app.access.AppLauncher
import com.alfred.app.access.PhoneControl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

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
        if ((name == "call" || name == "send_sms" || name == "whatsapp_message") && args.str("phone_number") == null && args.str("contact_name") != null) {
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
        "open_in_app" -> appIntent(args)
        else -> null
    }

    private fun appIntent(args: JsonObject): Intent? {
        val words = args.str("query") ?: return null
        val q = Uri.encode(words)
        fun note(pkg: String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, words).setPackage(pkg)
        val url = when (args.str("app")) {
            "youtube" -> "https://www.youtube.com/results?search_query=$q"
            "youtube_music" -> "https://music.youtube.com/search?q=$q"
            "spotify" -> "spotify:search:$q"
            "maps" -> "geo:0,0?q=$q"
            "photos" -> "https://photos.google.com/search/$q"
            "drive" -> "https://drive.google.com/drive/search?q=$q"
            "play_store" -> "market://search?q=$q"
            "amazon" -> "https://www.amazon.in/s?k=$q"
            "flipkart" -> "https://www.flipkart.com/search?q=$q"
            "instagram" -> "https://www.instagram.com/explore/search/keyword/?q=$q"
            "zomato" -> "https://www.zomato.com/search?q=$q"
            "swiggy" -> "https://www.swiggy.com/search?query=$q"
            "telegram" -> "tg://msg?text=$q"
            "linkedin" -> "https://www.linkedin.com/search/results/all/?keywords=$q"
            "reddit" -> "https://www.reddit.com/search/?q=$q"
            "x" -> "https://x.com/search?q=$q"
            "github" -> "https://github.com/search?q=$q"
            "netflix" -> "https://www.netflix.com/search?q=$q"
            "gmail" -> return Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:?body=$q"))
            "keep" -> return note("com.google.android.keep")
            else -> "https://www.google.com/search?q=$q"
        }
        return Intent(Intent.ACTION_VIEW, Uri.parse(url))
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
        if (name == "open_app") {
            val app = args.str("app_name") ?: return null to "No app was named."
            return AppLauncher(context).launchIntent(app)
        }
        if (name == "whatsapp_message") return whatsAppIntent(context, args)
        if (name == "phone_task") return null to "That job needs phone control, which only works while Alfred is open or hands-free is showing."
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

    /** What to ask the owner before a call or message, when confirmations are switched on. */
    private fun questionFor(name: String, args: JsonObject): String {
        val who = args.str("contact_name") ?: args.str("phone_number") ?: "this number"
        return when (name) {
            "call" -> "Call $who?"
            "send_sms" -> "Text $who: \"${args.str("message") ?: ""}\"?"
            else -> "WhatsApp $who: \"${args.str("message") ?: ""}\"?"
        }
    }

    /** Returns null on success, or a short description of what went wrong. */
    suspend fun run(context: Context, name: String, args: JsonObject): String? {
        if ((name == "call" || name == "send_sms" || name == "whatsapp_message") &&
            !PhoneControl.confirm(context, questionFor(name, args))
        ) {
            return "Cancelled."
        }
        when (name) {
            "open_app" -> return AppLauncher(context, AlfredAccessibilityService.instance)
                .open(args.str("app_name") ?: return "No app was named.")
            "whatsapp_message" -> return sendWhatsApp(context, args)
            "phone_task" -> {
                val goal = args.str("goal") ?: return "There was no task to do."
                val result = PhoneControl.runTask(context, goal)
                return if (result.success) null else result.message
            }
        }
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

    // ---- WhatsApp ----

    /** WhatsApp wants the number in full international form, without the plus sign. */
    private fun whatsAppNumber(context: Context, number: String): String? {
        val digits = number.filter { it.isDigit() || it == '+' }
        if (digits.startsWith("+")) return digits.drop(1).takeIf { it.length in 7..15 }
        if (digits.startsWith("00")) return digits.drop(2).takeIf { it.length in 7..15 }
        val tm = context.getSystemService(TelephonyManager::class.java)
        val iso = (
            tm?.simCountryIso?.takeIf { it.isNotBlank() }
                ?: tm?.networkCountryIso?.takeIf { it.isNotBlank() }
                ?: Locale.getDefault().country
            ).uppercase()
        val full = PhoneNumberUtils.formatNumberToE164(digits, iso) ?: return null
        return full.drop(1).takeIf { it.length in 7..15 }
    }

    private suspend fun whatsAppIntent(context: Context, args: JsonObject): Pair<Intent?, String?> {
        val message = args.str("message") ?: return null to "There was no message to send."
        val (number, problem) = resolveNumber(context, args)
        if (number.isNullOrEmpty()) return null to (problem ?: "I could not find a number.")
        val international = whatsAppNumber(context, number)
            ?: return null to "That number has no country code, so WhatsApp cannot use it."
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$international?text=" + Uri.encode(message)))
        if (context.packageManager.getLaunchIntentForPackage("com.whatsapp") != null) intent.setPackage("com.whatsapp")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent to null
    }

    /** Opens the chat with the message typed in, then presses send if phone control is on. */
    private suspend fun sendWhatsApp(context: Context, args: JsonObject): String? {
        val (intent, problem) = whatsAppIntent(context, args)
        if (intent == null) {
            // Not a saved contact with a number (a group, a chat from an unsaved number, two contacts with the
            // same name): let the phone agent find the chat in WhatsApp itself, asking if several fit.
            val who = args.str("contact_name") ?: args.str("phone_number")
            val message = args.str("message")
            if (who == null || message == null || !PhoneControl.isOn()) {
                return problem ?: "That request was not valid, so nothing was done."
            }
            val goal = "In WhatsApp, open the chat named \"$who\" (a contact or a group; use the search if it is " +
                "not visible), type the message \"$message\" and press send."
            val result = PhoneControl.runTask(context, goal)
            return if (result.success) null else result.message
        }
        val service = AlfredAccessibilityService.instance
        try {
            (service ?: context).startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            return "WhatsApp is not installed on this phone."
        } catch (e: SecurityException) {
            return "Android blocked that action. Check Alfred's permissions."
        }
        if (service == null) {
            return "I opened the chat with your message ready. Switch on phone control in Voice Lab and I can press send for you."
        }
        return if (PhoneControl.pressWhatsAppSend()) null else "I opened the chat but could not find the send button."
    }
}
