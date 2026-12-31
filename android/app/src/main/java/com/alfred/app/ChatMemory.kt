package com.alfred.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Imported chats, kept only on this phone. Only the few lines a question needs are sent with it. */
object ChatMemory {
    private const val FILE = "memory.db"
    private const val MAX_CHARS = 3500

    data class Chat(val name: String, val messages: Int, val from: String, val to: String)

    private class Db(context: Context) : SQLiteOpenHelper(context, FILE, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE VIRTUAL TABLE msg USING fts4(chat, sender, at, body, notindexed=at, tokenize=unicode61)")
        }

        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    }

    @Volatile private var helper: Db? = null

    private fun db(context: Context): SQLiteDatabase = synchronized(this) {
        (helper ?: Db(context.applicationContext).also { helper = it }).writableDatabase
    }

    /** Imports an exported .txt or .zip, replacing that chat if it was imported before. Returns a note. */
    fun import(context: Context, uri: Uri): String = runCatching {
        var file = "chat"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) file = it.getString(0) ?: file
        }
        val name = file.substringBeforeLast('.').replace(Regex("(?i)^whatsapp chat (with|-) *"), "").trim()
            .ifEmpty { "chat" }
        var count = 0
        val input = context.contentResolver.openInputStream(uri) ?: return "That file could not be opened."
        BufferedInputStream(input).use { stream ->
            val text = textOf(stream) ?: return "No chat text was found in that file."
            val db = db(context)
            db.beginTransaction()
            try {
                db.delete("msg", "chat = ?", arrayOf(name))
                ChatParser.parse(text.bufferedReader().lineSequence()) { line ->
                    db.insert(
                        "msg", null,
                        ContentValues().apply {
                            put("chat", name)
                            put("sender", line.sender)
                            put("at", line.at)
                            put("body", line.body)
                        },
                    )
                    count++
                }
                // An unreadable file must not wipe an earlier import.
                if (count > 0) db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (count == 0) "No messages were recognised. Is it a WhatsApp export?" else "Imported $count messages from $name."
    }.getOrElse { "Import failed: ${it.javaClass.simpleName}" }

    private fun textOf(stream: BufferedInputStream): InputStream? {
        stream.mark(4)
        val zipped = stream.read() == 'P'.code && stream.read() == 'K'.code
        stream.reset()
        if (!zipped) return stream
        val zip = ZipInputStream(stream)
        while (true) {
            val entry = zip.nextEntry ?: return null
            if (entry.name.endsWith(".txt", ignoreCase = true)) return zip
        }
    }

    fun chats(context: Context): List<Chat> {
        val out = ArrayList<Chat>()
        db(context).rawQuery("SELECT chat, count(*), min(at), max(at) FROM msg GROUP BY chat ORDER BY chat", null).use {
            while (it.moveToNext()) {
                out.add(Chat(it.getString(0), it.getInt(1), it.getString(2).take(10), it.getString(3).take(10)))
            }
        }
        return out
    }

    fun delete(context: Context, name: String) {
        db(context).delete("msg", "chat = ?", arrayOf(name))
    }

    private val ASKS = Regex("(?i)\\b(chats?|did (we|he|she|they)|have we|we talked|said|told me|remember when)\\b")
    private val COMMAND = Regex("(?i)^\\s*(send|call|message|text|remind|tell|open|set|play)\\b")
    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val STOP = (
        "the and for are was were did does what when where who why how that this with about from have has had " +
            "you your our his her him she they them chat chats said say tell told can could would should will " +
            "any ever last time remember me my we he it is in on of to do"
        ).split(" ").toSet()

    /** Lines from imported chats that bear on [message], or nothing. */
    fun context(context: Context, message: String): String = runCatching {
        if (!context.getDatabasePath(FILE).exists()) return ""
        val asks = ASKS.containsMatchIn(message)
        if (!asks && COMMAND.containsMatchIn(message)) return ""
        val words = message.lowercase().split(SPLIT).filter { it.isNotEmpty() }
        val all = chats(context)
        val named = all.filter { chat ->
            chat.name.lowercase().split(SPLIT).any { it.length >= 3 && it in words }
        }
        if (named.isEmpty() && !asks) return ""
        val targets = named.ifEmpty { all }
        val nameWords = targets.flatMap { it.name.lowercase().split(SPLIT) }.toSet()
        val terms = words.filter { it.length >= 3 && it !in STOP && it !in nameWords }.distinct().take(8)
        val db = db(context)
        val out = StringBuilder()
        for (chat in targets.take(2)) {
            out.append("Imported WhatsApp chat \"${chat.name}\": ${chat.messages} messages, ${chat.from} to ${chat.to}.\n")
        }
        val hits = ArrayList<Triple<Long, String, Int>>()
        if (terms.isNotEmpty()) {
            val match = terms.joinToString(" OR ") { "body:$it*" }
            db.rawQuery(
                "SELECT rowid, chat, body FROM msg WHERE msg MATCH ? ORDER BY rowid DESC LIMIT 600", arrayOf(match),
            ).use { c ->
                while (c.moveToNext()) {
                    val chat = c.getString(1)
                    if (targets.none { it.name == chat }) continue
                    val body = c.getString(2).lowercase()
                    hits.add(Triple(c.getLong(0), chat, terms.count { it in body }))
                }
            }
        }
        val spans = hits.sortedByDescending { it.third }.take(8).map { Triple(it.second, it.first - 2, it.first + 2) }
        val seen = HashSet<Long>()
        fun add(sql: String, args: Array<String>) {
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext() && out.length < MAX_CHARS) {
                    if (seen.add(c.getLong(0))) {
                        out.append("${c.getString(1)} ${c.getString(2)}: ${c.getString(3).take(220)}\n")
                    }
                }
            }
        }
        for ((chat, low, high) in spans) {
            add(
                "SELECT rowid, at, sender, body FROM msg WHERE chat = ? AND rowid BETWEEN $low AND $high ORDER BY rowid",
                arrayOf(chat),
            )
        }
        if (spans.isEmpty()) {
            out.append("No line matched the words; these are the latest:\n")
            add(
                "SELECT * FROM (SELECT rowid AS id, at, sender, body FROM msg WHERE chat = ? ORDER BY rowid DESC LIMIT 25) " +
                    "ORDER BY id",
                arrayOf(targets.first().name),
            )
        }
        out.toString().take(MAX_CHARS)
    }.getOrDefault("")
}
