package com.alfred.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

/** Photos and files from imported chats: kept on the phone, shown without the AI, described once. */
object MediaMemory {
    private val ATTACHED = Regex("^(.+?\\.\\w{2,5}) \\(file attached\\)", RegexOption.MULTILINE)
    private val PICTURES = setOf("jpg", "jpeg", "png")
    private val ASK = Regex(
        "(?i)\\b(show|send|give|find|get|open|see|want|need|another|more|any)\\b.*\\b(photos?|pics?|pictures?|images?|videos?|documents?|docs?|pdfs?|files?|voice notes?)\\b",
    )
    private val MORE = Regex(
        "(?i)^\\s*(?:(?:show|send|give)(?: me)? )?(?:another|more|next)(?: (?:one|photo|pic|picture|image|video)s?)?\\W*$",
    )
    @Volatile private var lastAsk = ""
    private val already = HashSet<String>()

    fun isAsk(message: String) = ASK.containsMatchIn(message) || (lastAsk.isNotEmpty() && MORE.containsMatchIn(message))

    /** Answers from the phone alone, or null when media is not what was asked for. */
    fun reply(context: Context, message: String): String? {
        val more = lastAsk.isNotEmpty() && MORE.containsMatchIn(message)
        if (!more) already.clear()
        val answer = search(context, if (more) lastAsk else message, already) ?: return null
        if (!more) lastAsk = message
        Regex("\\[\\[media:([^|\\]]+)").findAll(answer).forEach { already.add(it.groupValues[1]) }
        return answer
    }

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val SKIP = (
        "show send give find get open see me my the a an of from with and or in on photo photos pic pics picture " +
            "pictures image images video videos document documents doc docs pdf pdfs file files voice note notes " +
            "chat whatsapp he him his she her we us some all any that this please bro sent shared personal"
        ).split(" ").toSet()

    private val SAME = mapOf(
        "glasse" to listOf("glasses", "spectacle", "eyeglass", "eyewear"),
        "spec" to listOf("glasses", "spectacle", "eyeglass"),
        "spectacle" to listOf("glasses", "spectacle", "eyeglass"),
        "cake" to listOf("cake"),
        "bday" to listOf("birthday", "cake", "bday"),
        "birthday" to listOf("birthday", "cake", "bday"),
        "car" to listOf("car", "vehicle"),
    )

    private fun chatName(file: String) =
        file.substringBeforeLast('.').replace(Regex("(?i)^whatsapp chat (with|-) *"), "").trim().ifEmpty { "chat" }

    private fun folder(context: Context, chat: String) =
        File(context.filesDir, "media/" + chat.replace(Regex("[^\\p{L}\\p{N} _-]"), "_"))

    private fun <T> db(context: Context, use: (SQLiteDatabase) -> T): T? {
        val path = context.getDatabasePath("memory.db")
        if (!path.exists()) return null
        return SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("CREATE TABLE IF NOT EXISTS media2 (chat TEXT, name TEXT, note TEXT, PRIMARY KEY (chat, name))")
            use(it)
        }
    }

    fun notes(context: Context, chat: String): Map<String, String> = db(context) { db ->
        val out = HashMap<String, String>()
        db.rawQuery("SELECT name, note FROM media2 WHERE chat = ?", arrayOf(chat)).use {
            while (it.moveToNext()) out[it.getString(0)] = it.getString(1)
        }
        out
    } ?: emptyMap()

    /** The message with a described picture spelled out, so the description is read with the chat. */
    fun annotate(body: String, notes: Map<String, String>): String = ATTACHED.replace(body) {
        notes[it.groupValues[1]]?.let { note -> "[sent a photo: $note]" } ?: it.value
    }

    fun forget(context: Context, chat: String) {
        folder(context, chat).deleteRecursively()
        db(context) { it.delete("media2", "chat = ?", arrayOf(chat)) }
    }

    private fun displayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0).orEmpty()
        }
        return ""
    }

    /** Takes an exported zip, or the .txt and its media picked together. */
    fun importAll(context: Context, uris: List<Uri>): String = runCatching {
        val named = uris.map { it to displayName(context, it) }
        val main = named.firstOrNull { it.second.endsWith(".zip", true) }
            ?: named.firstOrNull { it.second.endsWith(".txt", true) && it.second.contains("chat", true) }
            ?: named.firstOrNull { it.second.endsWith(".txt", true) }
            ?: return "Pick the chat's .txt file together with its media, or the .zip."
        val note = ChatMemory.import(context, main.first)
        if (!note.startsWith("Imported")) return note
        val target = folder(context, chatName(main.second)).apply { mkdirs() }
        var saved = 0
        if (main.second.endsWith(".zip", true)) {
            ZipInputStream(context.contentResolver.openInputStream(main.first)!!.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    // Only the bare file name is kept, so nothing can be written outside the folder.
                    val name = File(entry.name).name
                    if (entry.isDirectory || name.startsWith(".") || name.endsWith(".txt", true)) continue
                    File(target, name).outputStream().use { zip.copyTo(it) }
                    saved++
                }
            }
        } else {
            for ((uri, name) in named) {
                if (uri == main.first || name.isEmpty()) continue
                context.contentResolver.openInputStream(uri)?.use { input ->
                    File(target, File(name).name).outputStream().use { input.copyTo(it) }
                    saved++
                }
            }
        }
        "$note Saved $saved media files."
    }.getOrElse { "Import failed: ${it.javaClass.simpleName}" }

    /** Answers "show me the photos..." from the phone alone, or null when that is not what was asked. */
    private fun search(context: Context, message: String, skip: Set<String>): String? = runCatching {
        if (Regex("(?i)\\b(take|click|capture)\\b").containsMatchIn(message)) return null
        if (!ASK.containsMatchIn(message) || Regex("(?i)\\bto\\s+\\w+$").containsMatchIn(message.trim())) return null
        val words = message.lowercase().split(SPLIT).filter { it.isNotEmpty() }
        if (!context.getDatabasePath("memory.db").exists()) return null
        val chats = ChatMemory.chats(context)
        val chat = chats.firstOrNull { c -> c.name.lowercase().split(SPLIT).any { it.length >= 3 && it in words && it !in SKIP } }
            ?: chats.singleOrNull() ?: return null
        val files = folder(context, chat.name).listFiles()?.associateBy { it.name } ?: emptyMap()
        if (files.isEmpty()) return null
        val wanted = when {
            words.any { it.startsWith("video") } -> setOf("mp4", "3gp", "mkv")
            words.any { it == "voice" } -> setOf("opus", "m4a", "mp3", "aac")
            words.any { it.startsWith("pdf") || it.startsWith("doc") || it.startsWith("file") } ->
                setOf("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "zip", "txt")
            else -> PICTURES
        }
        val month = MONTHS.indexOfFirst { m -> words.any { it.startsWith(m) && it.length >= 3 } && m != "may" }
        val year = words.firstOrNull { it.length == 4 && it.startsWith("20") }
        val terms = words.filter {
            it.length >= 3 && it !in SKIP && it != year && (month < 0 || !it.startsWith(MONTHS[month])) &&
                !chat.name.lowercase().contains(it)
        }
        val rows = ArrayList<Triple<String, String, String>>() // at, sender, body
        db(context) { db ->
            db.rawQuery("SELECT at, sender, body FROM msg WHERE chat = ? ORDER BY rowid", arrayOf(chat.name)).use {
                while (it.moveToNext()) rows.add(Triple(it.getString(0), it.getString(1), it.getString(2)))
            }
        }
        val notes = notes(context, chat.name)
        val generic = setOf("guy", "man", "boy", "girl", "woman", "person", "people", "someone", "wearing", "who", "has")
        val strong = terms.filter { it !in generic }.ifEmpty { terms }
        val found = ArrayList<Pair<Int, String>>() // score, line
        rows.forEachIndexed { i, row ->
            val name = ATTACHED.find(row.third)?.groupValues?.get(1) ?: return@forEachIndexed
            val file = files[name]?.takeIf { it.path !in skip } ?: return@forEachIndexed
            if (file.extension.lowercase() !in wanted) return@forEachIndexed
            if (year != null && !row.first.startsWith(year)) return@forEachIndexed
            if (month >= 0 && row.first.substring(5, 7).toInt() != month + 1) return@forEachIndexed
            val note = notes[name].orEmpty().lowercase()
            val talk = (rows.subList(maxOf(0, i - 2), minOf(rows.size, i + 3)).joinToString(" ") { it.third } + " " + name)
                .lowercase()
            val score = strong.sumOf { term ->
                val forms = SAME[term.removeSuffix("s")] ?: listOf(term.removeSuffix("s"))
                (if (forms.any { it in note }) 10 else 0) + (if (forms.any { it in talk }) 1 else 0)
            }
            found.add(score to "[[media:${file.path}|${row.first.take(10)}, ${row.second}]]")
        }
        if (found.isEmpty()) return "I found none of those in your chat with ${chat.name}."
        val pictures = wanted == PICTURES
        val seen = if (pictures) pictures(context, chat.name).count { it.name in notes } else 0
        val total = if (pictures) pictures(context, chat.name).size else 0
        val partly = if (pictures && seen < total) " Only $seen of $total photos are analysed so far (Menu, Memory)." else ""
        val matched = if (strong.isEmpty()) found else found.filter { it.first > 0 }
        if (matched.isEmpty()) return "No photo or file matches \"${strong.joinToString(" ")}\".$partly"
        val exact = matched.filter { it.first >= 10 }
        val shown = exact.ifEmpty { matched }.reversed().sortedByDescending { it.first }.take(10)
        val head = when {
            strong.isEmpty() -> "Latest ${shown.size} of ${matched.size} from ${chat.name}:"
            exact.isNotEmpty() -> "${shown.size} of ${exact.size} that show it, from ${chat.name}:$partly"
            else -> "None show it as far as I have analysed; these were sent while you talked about it:$partly"
        }
        head + "\n" + shown.joinToString("\n") { it.second }
    }.getOrNull()

    private fun small(file: File, side: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > side) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun pictures(context: Context, chat: String): List<File> =
        folder(context, chat).listFiles()?.filter { it.extension.lowercase() in PICTURES }.orEmpty()
            .sortedByDescending { it.name }

    /** Describes a few pictures in one request and saves the words. Throws when the server says no. */
    suspend fun describe(context: Context, chat: String, files: List<File>) = withContext(Dispatchers.IO) {
        val store = SessionStore(context)
        val server = store.loadServer() ?: error("No server is set up.")
        var session = store.load() ?: error("Sign in first.")
        if (session.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
            session = AuthRepository(store).refresh(session)
            store.save(session)
        }
        val ready = ArrayList<File>()
        val encoded = ArrayList<String>()
        for (file in files) {
            val picture = small(file, 768)
            if (picture == null) {
                save(context, chat, file.name, "a picture that would not open")
                continue
            }
            val bytes = ByteArrayOutputStream()
            picture.compress(Bitmap.CompressFormat.JPEG, 70, bytes)
            ready.add(file)
            encoded.add(Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP))
        }
        if (ready.isEmpty()) return@withContext
        val body = buildJsonObject { put("images", JsonArray(encoded.map { JsonPrimitive(it) })) }.toString()
        val request = Request.Builder().url(server.backendUrl + "/see/batch")
            .header("Authorization", "Bearer ${session.accessToken}")
            .post(body.toRequestBody(Http.jsonMedia)).build()
        Http.streamClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("The AI is busy or out of free quota (${response.code}).")
            val notes = Http.json.parseToJsonElement(text).jsonObject.getValue("notes").jsonArray
            ready.forEachIndexed { i, file ->
                val note = notes.getOrNull(i)?.jsonPrimitive?.content.orEmpty()
                if (note.isNotBlank()) save(context, chat, file.name, ChatParser.redact(note).take(400))
            }
        }
    }

    private fun save(context: Context, chat: String, name: String, note: String) {
        db(context) {
            it.insertWithOnConflict(
                "media2", null,
                ContentValues().apply {
                    put("chat", chat)
                    put("name", name)
                    put("note", note)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    fun open(context: Context, file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
            val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun thumbnail(file: File): Bitmap? = if (file.extension.lowercase() in PICTURES) small(file, 800) else null
}

/** A photo or file in the chat; tap to open it. */
@Composable
fun MediaTile(path: String, label: String) {
    val context = LocalContext.current
    val file = remember(path) { File(path) }
    var viewing by remember(path) { mutableStateOf(false) }
    if (viewing) MediaViewer(file) { viewing = false }
    val picture by produceState<Bitmap?>(null, path) { value = withContext(Dispatchers.IO) { MediaMemory.thumbnail(file) } }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Manor.Panel)
            .clickable { viewing = true },
    ) {
        picture?.let {
            Image(
                it.asImageBitmap(), label, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
            )
        }
        Text(
            if (picture == null) "${file.name}\n$label" else label, color = Manor.IvorySoft, fontSize = 13.sp,
            modifier = Modifier.padding(12.dp),
        )
    }
}

/** Describes the chat's photos, a few at a time, while the Memory screen is open. */
@Composable
fun MediaButtons(chat: String) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var total by remember { mutableStateOf(0) }
    var done by remember { mutableStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    LaunchedEffect(chat) {
        withContext(Dispatchers.IO) {
            val all = MediaMemory.pictures(context, chat)
            val notes = MediaMemory.notes(context, chat)
            total = all.size
            done = all.count { it.name in notes }
        }
    }
    if (total == 0) return
    Text(
        when {
            running -> "Analysing\u2026 $done of $total"
            done >= total -> "All $total photos analysed"
            else -> "Analyse photos ($done of $total done)"
        },
        color = Manor.Gold, fontSize = 13.sp,
        modifier = Modifier.clickable(enabled = !running && done < total) {
            running = true
            problem = ""
            scope.launch {
                try {
                    val waiting = withContext(Dispatchers.IO) {
                        val notes = MediaMemory.notes(context, chat)
                        MediaMemory.pictures(context, chat).filter { it.name !in notes }
                    }
                    for (group in waiting.chunked(6)) {
                        MediaMemory.describe(context, chat, group)
                        done += group.size
                        delay(6_000) // stays under the free per-minute limit
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    problem = e.message.orEmpty()
                }
                running = false
            }
        }.padding(vertical = 8.dp),
    )
    if (problem.isNotEmpty()) Text(problem, color = Manor.Danger, fontSize = 12.sp)
}
