package com.alfred.app

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.view.accessibility.AccessibilityEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Renaming imported chats, and learning lasting facts from them. */
object ChatStore {
    private fun prefs(context: Context) = context.getSharedPreferences("alfred_chats", Context.MODE_PRIVATE)

    fun <T> db(context: Context, use: (SQLiteDatabase) -> T): T? {
        val path = context.getDatabasePath("memory.db")
        if (!path.exists()) return null
        return SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("CREATE TABLE IF NOT EXISTS facts (chat TEXT, fact TEXT)")
            use(it)
        }
    }

    /** The name a WhatsApp contact's chat is kept under here. */
    fun chatFor(context: Context, contact: String): String = prefs(context).getString("as_$contact", null) ?: contact

    private fun folder(context: Context, chat: String) =
        File(context.filesDir, "media/" + chat.replace(Regex("[^\\p{L}\\p{N} _-]"), "_"))

    fun rename(context: Context, old: String, new: String) {
        db(context) { db ->
            for (table in listOf("msg", "media2", "facts")) {
                runCatching { db.execSQL("UPDATE $table SET chat = ? WHERE chat = ?", arrayOf(new, old)) }
            }
        }
        folder(context, old).renameTo(folder(context, new))
        val edit = prefs(context).edit()
        // Messages that arrive under the old WhatsApp name keep going to this chat.
        prefs(context).all.filter { it.key.startsWith("as_") && it.value == old }.keys.forEach { edit.putString(it, new) }
        edit.putString("as_$old", new).putLong("read_$new", prefs(context).getLong("read_$old", 0)).apply()
    }

    fun facts(context: Context, chat: String): String = db(context) { db ->
        val out = StringBuilder()
        db.rawQuery("SELECT fact FROM facts WHERE chat = ? ORDER BY rowid DESC", arrayOf(chat)).use {
            while (it.moveToNext() && out.length < 8000) out.append("- ").append(it.getString(0)).append('\n')
        }
        if (out.isEmpty()) "" else "\nFacts learned earlier:\n$out"
    }.orEmpty()

    /** Reads the next unread part of a chat and saves its facts. False when nothing is left. */
    suspend fun learnNext(context: Context, chat: String): Boolean = withContext(Dispatchers.IO) {
        var last = prefs(context).getLong("read_$chat", 0)
        val text = StringBuilder()
        db(context) { db ->
            db.rawQuery(
                "SELECT rowid, at, sender, body FROM msg WHERE chat = ? AND rowid > $last ORDER BY rowid", arrayOf(chat),
            ).use {
                while (text.length < 30_000 && it.moveToNext()) {
                    last = it.getLong(0)
                    text.append("${it.getString(1)} ${it.getString(2)}: ${it.getString(3).take(300)}\n")
                }
            }
        }
        if (text.isEmpty()) return@withContext false
        val store = SessionStore(context)
        val server = store.loadServer() ?: error("No server is set up.")
        var session = store.load() ?: error("Sign in first.")
        if (session.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
            session = AuthRepository(store).refresh(session)
            store.save(session)
        }
        val request = Request.Builder().url(server.backendUrl + "/learn")
            .header("Authorization", "Bearer ${session.accessToken}")
            .post(JSONObject().put("text", text.toString()).toString().toRequestBody(Http.jsonMedia)).build()
        Http.streamClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("The AI is busy or out of free quota (${response.code}).")
            val facts = JSONObject(body).getJSONArray("facts")
            db(context) { db ->
                for (i in 0 until facts.length()) {
                    db.insert(
                        "facts", null,
                        ContentValues().apply {
                            put("chat", chat)
                            put("fact", ChatParser.redact(facts.getString(i)).take(300))
                        },
                    )
                }
            }
        }
        prefs(context).edit().putLong("read_$chat", last).apply()
        true
    }
}

/** Saves the messages visible in an open WhatsApp chat, both sides, for chats already imported. */
object ScreenCapture {
    private var lastLook = 0L

    fun take(service: AccessibilityService, event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != "com.whatsapp") return
        val now = System.currentTimeMillis()
        if (now - lastLook < 1500) return
        lastLook = now
        runCatching {
            val root = service.rootInActiveWindow ?: return
            val title = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/conversation_contact_name")
                .firstOrNull()?.text?.toString() ?: return
            val seen = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/message_text").mapNotNull { node ->
                val text = node.text?.toString() ?: return@mapNotNull null
                // Only our own messages carry a delivery tick.
                val mine = node.parent?.findAccessibilityNodeInfosByViewId("com.whatsapp:id/status")?.isNotEmpty() == true
                mine to ChatParser.redact(text)
            }
            if (seen.isEmpty()) return
            val context = service.applicationContext
            Thread { save(context, ChatStore.chatFor(context, title), title, seen) }.start()
        }
    }

    private fun save(context: Context, chat: String, title: String, seen: List<Pair<Boolean, String>>) {
        runCatching {
            ChatStore.db(context) { db ->
                val known = HashSet<String>()
                db.rawQuery("SELECT body FROM msg WHERE chat = ? ORDER BY rowid DESC LIMIT 600", arrayOf(chat)).use {
                    while (it.moveToNext()) known.add(it.getString(0))
                }
                if (known.isEmpty()) return@db
                val at = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
                for ((mine, body) in seen) {
                    if (!known.add(body)) continue
                    db.insert(
                        "msg", null,
                        ContentValues().apply {
                            put("chat", chat)
                            put("sender", if (mine) "Me" else title)
                            put("at", at)
                            put("body", body)
                        },
                    )
                }
            }
        }
    }
}

/** Under each chat on the Memory screen. */
@Composable
fun ChatExtrasRow(chat: String, onChanged: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var status by remember(chat) { mutableStateOf("") }
    var running by remember(chat) { mutableStateOf(false) }
    var naming by remember(chat) { mutableStateOf<String?>(null) }
    Column {
        Text(
            if (running) status else "Read and learn from this chat", color = Manor.Gold, fontSize = 13.sp,
            modifier = Modifier.clickable(enabled = !running) {
                running = true
                status = "Reading\u2026"
                scope.launch {
                    var parts = 0
                    var problem = ""
                    try {
                        while (parts < 10 && ChatStore.learnNext(context, chat)) {
                            parts++
                            status = "Reading\u2026 $parts parts done"
                            delay(6_000)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        problem = e.message.orEmpty()
                    }
                    running = false
                    status = problem.ifEmpty { if (parts < 10) "All read." else "Tap again to read more." }
                }
            }.padding(vertical = 6.dp),
        )
        if (!running && status.isNotEmpty()) Text(status, color = Manor.Muted, fontSize = 12.sp)
        val draft = naming
        if (draft == null) {
            Text("Rename", color = Manor.Gold, fontSize = 13.sp, modifier = Modifier.clickable { naming = chat }.padding(vertical = 6.dp))
        } else {
            OutlinedTextField(draft, { naming = it }, singleLine = true, label = { Text("Name") })
            Text(
                "Save name", color = Manor.Gold, fontSize = 13.sp,
                modifier = Modifier.clickable(enabled = draft.isNotBlank()) {
                    scope.launch {
                        if (draft.trim() != chat) withContext(Dispatchers.IO) { ChatStore.rename(context, chat, draft.trim()) }
                        naming = null
                        onChanged()
                    }
                }.padding(vertical = 6.dp),
            )
        }
    }
}
