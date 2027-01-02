package com.alfred.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.Base64
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

private val ATTACHED_NAME = Regex("^(.+?\\.\\w{2,5}) \\(file attached\\)", RegexOption.MULTILINE)

/** A signed-in request to Alfred's server. Call off the main thread. */
object ServerCall {
    fun post(context: Context, path: String, body: JSONObject): JSONObject {
        val store = SessionStore(context)
        val server = store.loadServer() ?: error("No server is set up.")
        var session = store.load() ?: error("Sign in first.")
        if (session.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
            session = runBlocking { AuthRepository(store).refresh(session) }
            store.save(session)
        }
        val request = Request.Builder().url(server.backendUrl + path)
            .header("Authorization", "Bearer ${session.accessToken}")
            .post(body.toString().toRequestBody(Http.jsonMedia)).build()
        return Http.streamClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("The AI is busy or out of free quota (${response.code}).")
            JSONObject(text)
        }
    }
}

/** The chat's files, read where WhatsApp already keeps them, so nothing is stored twice. */
object Gallery {
    private var index: Map<String, File> = emptyMap()
    private var indexedAt = 0L

    fun connected(): Boolean = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    @Synchronized
    private fun whatsapp(): Map<String, File> {
        if (!connected()) return emptyMap()
        if (System.currentTimeMillis() - indexedAt > 120_000) {
            val root = Environment.getExternalStorageDirectory()
            index = listOf("Android/media/com.whatsapp/WhatsApp/Media", "WhatsApp/Media")
                .map { File(root, it) }.filter { it.isDirectory }
                .flatMap { folder -> folder.walkTopDown().filter { it.isFile }.toList() }
                .associateBy { it.name }
            indexedAt = System.currentTimeMillis()
        }
        return index
    }

    private fun copies(context: Context, chat: String) =
        File(context.filesDir, "media/" + chat.replace(Regex("[^\\p{L}\\p{N} _-]"), "_"))

    /** Every file of this chat that is on the phone, by name. */
    fun files(context: Context, chat: String): Map<String, File> {
        val out = HashMap<String, File>()
        val shared = whatsapp()
        if (shared.isNotEmpty()) {
            ChatStore.db(context) { db ->
                db.rawQuery("SELECT body FROM msg WHERE chat = ? AND body LIKE '%(file attached)%'", arrayOf(chat)).use {
                    while (it.moveToNext()) {
                        val name = ATTACHED_NAME.find(it.getString(0))?.groupValues?.get(1) ?: continue
                        shared[name]?.let { file -> out[name] = file }
                    }
                }
            }
        }
        copies(context, chat).listFiles()?.forEach { out[it.name] = it }
        return out
    }

    /** Removes Alfred's copies of files WhatsApp still has. Returns the bytes freed. */
    fun freeCopies(context: Context): Long {
        val shared = whatsapp()
        var freed = 0L
        File(context.filesDir, "media").listFiles()?.forEach { folder ->
            if (folder.name == "videos") return@forEach
            folder.listFiles()?.forEach { copy ->
                val original = shared[copy.name]
                val size = copy.length()
                if (original != null && original.length() == size && copy.delete()) freed += size
            }
        }
        return freed
    }
}

@Composable
fun WhatsAppFolder() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    val connected = Gallery.connected()
    Text(
        if (connected) "WhatsApp folder connected \u2713  Tap to remove duplicate copies" else "Connect WhatsApp's media folder (allow all files)",
        color = Manor.Gold, fontSize = 14.sp,
        modifier = Modifier.clickable {
            if (connected) {
                scope.launch {
                    val freed = withContext(Dispatchers.IO) { Gallery.freeCopies(context) }
                    note = "Freed ${freed / 1_048_576} MB."
                }
            } else if (Build.VERSION.SDK_INT >= 30) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + context.packageName),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }.padding(vertical = 8.dp),
    )
    if (note.isNotEmpty()) Text(note, color = Manor.Muted, fontSize = 12.sp)
}

/** Other words for a search word, including Hindi and Marathi spellings, asked once and remembered. */
object Meaning {
    private val cache = HashMap<String, List<String>>()

    @Synchronized
    fun words(context: Context, term: String): List<String> = cache.getOrPut(term) {
        runCatching {
            val words = ServerCall.post(context, "/expand", JSONObject().put("word", term)).getJSONArray("words")
            (0 until words.length()).map { words.getString(it).lowercase() }.filter { it.length >= 3 }
        }.getOrDefault(emptyList())
    }
}

/** Long videos and large PDFs are too big to send whole, so a few pictures of them are sent instead. */
object Frames {
    fun needed(file: File): Boolean {
        val type = file.extension.lowercase()
        return type == "mp4" || ((type == "pdf" || type in SoundParts.TYPES) && file.length() > 3_000_000)
    }

    private fun encode(bitmap: Bitmap): String {
        val side = maxOf(bitmap.width, bitmap.height)
        val small = if (side > 768) {
            Bitmap.createScaledBitmap(bitmap, bitmap.width * 768 / side, bitmap.height * 768 / side, true)
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 70, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun of(file: File): List<String> {
        if (file.extension.lowercase() == "pdf") {
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { pdf ->
                    (0 until minOf(pdf.pageCount, 6)).map { i ->
                        pdf.openPage(i).use { page ->
                            val bitmap = Bitmap.createBitmap(768, 768 * page.height / page.width, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            encode(bitmap)
                        }
                    }
                }
            }
        }
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.path)
            val millis = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            return (0 until 6).mapNotNull { reader.getFrameAtTime(millis * 1000 * it / 6)?.let(::encode) }
        } finally {
            reader.release()
        }
    }

    fun study(context: Context, chat: String, file: File) {
        val audio = file.extension.lowercase() in SoundParts.TYPES
        val pictures = if (audio) emptyList() else of(file)
        val note = if (audio) {
            SoundParts.notes(context, file).ifEmpty { "a recording that could not be read" }
        } else if (pictures.isEmpty()) {
            "a file that could not be opened"
        } else {
            val notes = ServerCall.post(context, "/see/batch", JSONObject().put("images", JSONArray(pictures)))
                .getJSONArray("notes")
            val what = if (file.extension.lowercase() == "pdf") "document pages" else "video scenes"
            val said = if (file.extension.lowercase() == "mp4") SoundParts.notes(context, file) else ""
            what + ": " + (0 until notes.length()).joinToString("; ") { notes.getString(it) } +
                if (said.isEmpty()) "" else ". Said: $said"
        }
        SQLiteDatabase.openDatabase(context.getDatabasePath("memory.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS media2 (chat TEXT, name TEXT, note TEXT, PRIMARY KEY (chat, name))")
            db.insertWithOnConflict(
                "media2", null,
                ContentValues().apply {
                    put("chat", chat)
                    put("name", file.name)
                    put("note", ChatParser.redact(note.replace("\n", " ")).take(900))
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }
}

/** Photos of people only, and an MP4 of them that can be shared. */
object MemoryVideo {
    private val PEOPLE = Regex("(?i)\\b(people|persons?|man|men|woman|women|boys?|girls?|friends|group|selfie|couple|child|children)\\b")
    private val NOT = Regex(
        "(?i)\\b(screenshot|document|receipt|meme|poster|paper|textbook|handwritten|diagram|chart|advertisement|whiteboard|sticker|no people|0 people)\\b",
    )

    /** Oldest first, at most 30, spread over the whole chat. Needs analysed photos. */
    fun curated(context: Context, chat: String): List<File> {
        val notes = MediaMemory.notes(context, chat)
        val all = MediaMemory.pictures(context, chat).reversed()
            .filter { val note = notes[it.name].orEmpty(); PEOPLE.containsMatchIn(note) && !NOT.containsMatchIn(note) }
        return if (all.size <= 30) all else (0 until 30).map { all[it * all.size / 30] }
    }

    fun make(context: Context, chat: String): File {
        val photos = curated(context, chat)
        require(photos.isNotEmpty()) { "Analyse the photos first." }
        val folder = File(context.filesDir, "media/videos").apply { mkdirs() }
        val target = File(folder, "memories_" + chat.replace(Regex("[^\\p{L}\\p{N}]"), "_") + ".mp4")
        val width = 720
        val height = 1280
        val rate = 10
        val format = MediaFormat.createVideoFormat("video/avc", width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, rate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType("video/avc")
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        val muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var written = 0L
        val info = MediaCodec.BufferInfo()
        fun drain(end: Boolean) {
            if (end) codec.signalEndOfInputStream()
            var waits = 0
            while (waits < 500) {
                val i = codec.dequeueOutputBuffer(info, 10_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (i >= 0) {
                    val buffer = codec.getOutputBuffer(i)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (buffer != null && info.size > 0 && track >= 0) {
                        info.presentationTimeUs = written * 1_000_000L / rate
                        written++
                        muxer.writeSampleData(track, buffer, info)
                    }
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } else {
                    if (!end) return
                    waits++
                }
            }
        }
        try {
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            for (photo in photos) {
                val bitmap = MediaMemory.thumbnail(photo) ?: continue
                val fit = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
                for (frame in 0 until 25) {
                    val scale = fit * (1f + 0.08f * frame / 25)
                    val w = bitmap.width * scale
                    val h = bitmap.height * scale
                    val canvas = surface.lockHardwareCanvas()
                    canvas.drawColor(Color.BLACK)
                    canvas.drawBitmap(bitmap, null, RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2), paint)
                    surface.unlockCanvasAndPost(canvas)
                    drain(false)
                }
            }
            drain(true)
        } finally {
            runCatching { codec.stop() }
            codec.release()
            surface.release()
            runCatching { muxer.stop() }
            muxer.release()
        }
        return target
    }

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, "Share video").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
fun ShareVideo(chat: String, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("\u2934  Make and share video") }
    var busy by remember { mutableStateOf(false) }
    Text(
        status, color = Manor.Gold, fontSize = 15.sp,
        modifier = modifier.clickable(enabled = !busy) {
            busy = true
            status = "Making the video\u2026"
            scope.launch {
                status = try {
                    val file = withContext(Dispatchers.Default) { MemoryVideo.make(context, chat) }
                    MemoryVideo.share(context, file)
                    "\u2934  Share again"
                } catch (e: Exception) {
                    "Could not make it: ${e.message}"
                }
                busy = false
            }
        }.padding(18.dp),
    )
}

/** Slides in, once, as it first appears. */
fun Modifier.entrance(wanted: Boolean): Modifier = composed {
    val shown = remember { Animatable(if (wanted) 0f else 1f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(320)) }
    graphicsLayer {
        alpha = shown.value
        translationY = (1f - shown.value) * 48f
    }
}

/** A tap that gives under the finger and ticks. */
fun Modifier.pressable(onClick: () -> Unit): Modifier = composed {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val size by animateFloatAsState(if (pressed) 0.96f else 1f, label = "press")
    val haptics = LocalHapticFeedback.current
    graphicsLayer {
        scaleX = size
        scaleY = size
    }.clickable(interactionSource = touch, indication = null) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
}
