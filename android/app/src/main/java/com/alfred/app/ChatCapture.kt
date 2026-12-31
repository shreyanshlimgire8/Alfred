package com.alfred.app

import android.app.Notification
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.service.notification.StatusBarNotification
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Adds new WhatsApp messages from an already imported chat to the memory, as their notifications arrive. */
object ChatCapture {
    private val SUMMARY = Regex("(?i)^\\d+ (new )?messages?$")

    fun take(context: Context, sbn: StatusBarNotification) {
        runCatching {
            if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return
            val n = sbn.notification
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
            val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                .replace(Regex(" \\(\\d+ (new )?messages?\\)$"), "").trim()
            val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
            if (title.isEmpty() || text.isEmpty() || SUMMARY.matches(text)) return
            val path = context.getDatabasePath("memory.db")
            if (!path.exists()) return
            SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                val last = db.rawQuery(
                    "SELECT body FROM msg WHERE chat = ? ORDER BY rowid DESC LIMIT 1", arrayOf(ChatStore.chatFor(context, title)),
                ).use { if (it.moveToFirst()) it.getString(0) else null }
                // No rows means the chat was never imported; the same words again is a repeated notification.
                val body = ChatParser.redact(text)
                if (last == null || last == body) return
                db.insert(
                    "msg", null,
                    ContentValues().apply {
                        put("chat", ChatStore.chatFor(context, title))
                        put("sender", title)
                        put("at", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(sbn.postTime)))
                        put("body", body)
                    },
                )
            }
        }
    }
}
