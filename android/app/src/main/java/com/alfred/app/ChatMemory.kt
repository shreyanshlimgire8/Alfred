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

/** Imported chats, kept on this phone. A question about one sends that chat with it. */
object ChatMemory {
    private const val FILE = "memory.db"

    /** About 70,000 tokens: small chats are read whole, so nothing is missed by a word search. */
    private const val MAX_CHARS = 240_000
    private const val FOLLOW_UP_MS = 15 * 60_000L

    @Volatile var app: Context? = null
    @Volatile private var lastChat = ""
    @Volatile private var lastAt = 0L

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
        MediaMemory.forget(context, name)
        db(context).delete("msg", "chat = ?", arrayOf(name))
    }

    private val ASKS = Regex("(?i)\\b(chats?|memory|did (we|he|she|they)|have we|we talked|told me|remember when)\\b")
    private val FOLLOW = Regex("(?i)\\b(he|him|his|she|her|chats?|memory|messages?)\\b")
    private val COMMAND = Regex("(?i)^\\s*(send|call|message|text|remind|tell (?!me)|open|set|play)\\b")
    private val WEB = Regex("(?i)\\b(web|google|internet|online)\\b")
    private val ATTACHED = Regex("\\S+\\.(\\w{2,5}) \\(file attached\\)")
    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val STOP = (
        "the and for are was were did does what when where who why how that this with about from have has had " +
            "you your our his her him she they them chat chats said say tell told can could would should will " +
            "any ever last time remember me my we he it is in on of to do"
        ).split(" ").toSet()

    /** A sent file as a short note: Alfred cannot see what was in it. */
    private fun tidy(body: String): String = ATTACHED.replace(body) {
        when (it.groupValues[1].lowercase()) {
            "jpg", "jpeg", "png" -> "[sent a photo]"
            "webp" -> "[sticker]"
            "mp4" -> "[sent a video]"
            "opus", "m4a", "mp3" -> "[sent a voice note]"
            else -> "[sent a file]"
        }
    }

    /** The imported chat that [message] is about, as text, or nothing. */
    fun context(context: Context, message: String): String = runCatching {
        if (!context.getDatabasePath(FILE).exists()) return ""
        if (COMMAND.containsMatchIn(message) || WEB.containsMatchIn(message)) return ""
        val words = message.lowercase().split(SPLIT).filter { it.isNotEmpty() }
        val all = chats(context)
        var chat = all.firstOrNull { c -> c.name.lowercase().split(SPLIT).any { it.length >= 3 && it in words } }
        val following = System.currentTimeMillis() - lastAt < FOLLOW_UP_MS && FOLLOW.containsMatchIn(message)
        if (chat == null && following) chat = all.firstOrNull { it.name == lastChat }
        if (chat == null && message.contains("best friend", ignoreCase = true)) {
            val told = ClientHints.memories().filter { it.contains("best friend", ignoreCase = true) }.joinToString(" ").lowercase()
            chat = all.firstOrNull { c -> c.name.lowercase().split(SPLIT).any { it.length >= 3 && it in told } }
        }
        if (chat == null && ASKS.containsMatchIn(message)) chat = all.singleOrNull()
        if (chat == null) return ""
        lastChat = chat.name
        lastAt = System.currentTimeMillis()

        val notes = MediaMemory.notes(context, chat.name)
        val db = db(context)
        val ids = ArrayList<Long>()
        val lines = ArrayList<String>()
        db.rawQuery("SELECT rowid, at, sender, body FROM msg WHERE chat = ? ORDER BY rowid", arrayOf(chat.name)).use {
            while (it.moveToNext()) {
                ids.add(it.getLong(0))
                lines.add("${it.getString(1)} ${it.getString(2)}: ${tidy(MediaMemory.annotate(it.getString(3), notes)).take(600)}")
            }
        }
        val keep = BooleanArray(lines.size)
        var size = 0
        fun take(i: Int, limit: Int) {
            if (i in lines.indices && !keep[i] && size + lines[i].length < limit) {
                keep[i] = true
                size += lines[i].length + 1
            }
        }
        if (lines.sumOf { it.length + 1 } > MAX_CHARS) {
            // Too long to send whole: first the places that mention the words, then the newest.
            val nameWords = chat.name.lowercase().split(SPLIT).toSet()
            val terms = words.filter { it.length >= 3 && it !in STOP && it !in nameWords }.distinct().take(8).let { found -> found + found.flatMap { Meaning.words(context, it) } }
            lines.indices
                .map { i -> i to terms.count { it in lines[i].lowercase() } }
                .filter { it.second > 0 }
                .sortedByDescending { it.second }
                .take(150)
                .forEach { (i, _) -> for (j in i - 6..i + 12) take(j, MAX_CHARS / 2) }
        }
        for (i in lines.indices.reversed()) take(i, MAX_CHARS)
        val title = "WhatsApp chat \"${chat.name}\", ${chat.messages} messages, ${chat.from} to ${chat.to}."
        title + ChatStore.facts(context, chat.name) + "\n" + lines.filterIndexed { i, _ -> keep[i] }.joinToString("\n")
    }.getOrDefault("")
}
