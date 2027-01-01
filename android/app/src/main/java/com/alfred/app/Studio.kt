package com.alfred.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File

/** Writes down what is said in voice notes and what is in documents and short videos, once each. */
object MediaStudy {
    private val TYPES = mapOf(
        "opus" to "audio/ogg", "ogg" to "audio/ogg", "m4a" to "audio/mp4", "mp3" to "audio/mpeg", "aac" to "audio/aac",
        "pdf" to "application/pdf", "mp4" to "video/mp4",
    )

    fun waiting(context: Context, chat: String): List<File> {
        val folder = File(context.filesDir, "media/" + chat.replace(Regex("[^\\p{L}\\p{N} _-]"), "_"))
        val done = MediaMemory.notes(context, chat)
        return Gallery.files(context, chat).values
            .filter { it.extension.lowercase() in TYPES && it.name !in done && it.length() > 0 && (it.length() <= 3_000_000 || Frames.needed(it)) }
            .sortedByDescending { it.lastModified() }
    }

    /** Throws when the server says no. */
    suspend fun describe(context: Context, chat: String, file: File) = withContext(Dispatchers.IO) {
        if (Frames.needed(file)) {
            Frames.study(context, chat, file)
            return@withContext
        }
        val store = SessionStore(context)
        val server = store.loadServer() ?: error("No server is set up.")
        var session = store.load() ?: error("Sign in first.")
        if (session.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
            session = AuthRepository(store).refresh(session)
            store.save(session)
        }
        val body = JSONObject().put("mime", TYPES.getValue(file.extension.lowercase()))
            .put("data", Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)).toString()
        val request = Request.Builder().url(server.backendUrl + "/describe")
            .header("Authorization", "Bearer ${session.accessToken}")
            .post(body.toRequestBody(Http.jsonMedia)).build()
        Http.streamClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("The AI is busy or out of free quota (${response.code}).")
            val note = ChatParser.redact(JSONObject(text).getString("note").replace("\n", " ")).take(700)
            SQLiteDatabase.openDatabase(context.getDatabasePath("memory.db").path, null, SQLiteDatabase.OPEN_READWRITE)
                .use { db ->
                    db.execSQL("CREATE TABLE IF NOT EXISTS media2 (chat TEXT, name TEXT, note TEXT, PRIMARY KEY (chat, name))")
                    db.insertWithOnConflict(
                        "media2", null,
                        ContentValues().apply {
                            put("chat", chat)
                            put("name", file.name)
                            put("note", note)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
        }
    }
}

/** The nightly read: while charging and online, learns from the chats a little at a time. */
class LearnJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.IO).launch {
            try {
                for (chat in ChatMemory.chats(applicationContext)) {
                    var parts = 0
                    while (parts < 4 && ChatStore.learnNext(applicationContext, chat.name)) {
                        parts++
                        delay(8_000)
                    }
                    for (file in MediaStudy.waiting(applicationContext, chat.name).take(15)) {
                        MediaStudy.describe(applicationContext, chat.name, file)
                        delay(8_000)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("LearnJob", "Stopped for tonight", e)
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }

    companion object {
        fun schedule(context: Context) {
            runCatching {
                val jobs = context.getSystemService(JobScheduler::class.java)
                jobs.cancel(42)
                if (jobs.getPendingJob(43) != null) return
                jobs.schedule(
                    JobInfo.Builder(43, ComponentName(context, LearnJob::class.java))
                        .setRequiresBatteryNotLow(true)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPeriodic(24L * 60 * 60 * 1000)
                        .build(),
                )
            }
        }
    }
}

@Composable
fun StudyRow(chat: String) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var round by remember(chat) { mutableStateOf(0) }
    var running by remember(chat) { mutableStateOf(false) }
    var problem by remember(chat) { mutableStateOf("") }
    val left by produceState(0, chat, round) {
        value = withContext(Dispatchers.IO) { MediaStudy.waiting(context, chat).size }
    }
    if (left == 0) return
    Text(
        if (running) "Studying\u2026 $left left" else "Study voice notes, documents and videos ($left)",
        color = Manor.Gold, fontSize = 13.sp,
        modifier = Modifier.clickable(enabled = !running) {
            running = true
            problem = ""
            scope.launch {
                try {
                    for (file in withContext(Dispatchers.IO) { MediaStudy.waiting(context, chat) }.take(30)) {
                        MediaStudy.describe(context, chat, file)
                        round++
                        delay(6_000)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    problem = e.message.orEmpty()
                }
                running = false
            }
        }.padding(vertical = 6.dp),
    )
    if (problem.isNotEmpty()) Text(problem, color = Manor.Danger, fontSize = 12.sp)
}

/** "Make a memory video of ...": the photos played as a moving slideshow. */
object Memories {
    private val ASK = Regex("(?i)\\b(memory|memories)\\s+(video|reel|slideshow)\\b|\\bslideshow\\b|\\bvideo of (our )?memories\\b")

    fun reply(context: Context, message: String): String? = runCatching {
        if (!ASK.containsMatchIn(message)) return null
        val words = message.lowercase()
        val chats = ChatMemory.chats(context)
        val chat = chats.firstOrNull { c -> c.name.lowercase().split(" ").any { it.length >= 3 && it in words } }
            ?: chats.singleOrNull() ?: return null
        val count = MediaMemory.pictures(context, chat.name).size
        if (count == 0) return "I have no photos from ${chat.name} yet. Import that chat with its media."
        "Your memories with ${chat.name}:\n[[media:slideshow:${chat.name}|Tap to play]]"
    }.getOrNull()
}

@Composable
fun Slideshow(chat: String) {
    val context = LocalContext.current.applicationContext
    var open by remember { mutableStateOf(false) }
    Text(
        "\u25B6  Play memories with $chat", color = Manor.Night, fontSize = 15.sp,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Manor.Gold)
            .clickable { open = true }.padding(18.dp),
    )
    if (!open) return
    val photos by produceState(emptyList<File>(), chat) {
        value = withContext(Dispatchers.IO) {
            MemoryVideo.curated(context, chat)
        }
    }
    var index by remember { mutableStateOf(0) }
    LaunchedEffect(photos) {
        while (photos.isNotEmpty()) {
            delay(3_500)
            index = (index + 1) % photos.size
        }
    }
    val zoom by rememberInfiniteTransition(label = "drift").animateFloat(
        1f, 1.12f, infiniteRepeatable(tween(3_500, easing = LinearEasing), RepeatMode.Reverse), label = "zoom",
    )
    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Crossfade(photos.getOrNull(index), animationSpec = tween(900), label = "photo") { file ->
                val picture by produceState<ImageBitmap?>(null, file) {
                    value = withContext(Dispatchers.IO) { file?.let { MediaMemory.thumbnail(it)?.asImageBitmap() } }
                }
                picture?.let {
                    Image(
                        it, null, contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom },
                    )
                }
            }
            if (photos.isEmpty()) {
                Text("No photos of people yet. Analyse this chat's photos on the Memory screen.", color = Manor.Gold, modifier = Modifier.padding(28.dp))
            } else {
                ShareVideo(chat, Modifier.align(Alignment.BottomCenter))
            }
            Text(
                "\u2715  Close", color = Manor.Gold, fontSize = 15.sp,
                modifier = Modifier.align(Alignment.TopStart).clickable { open = false }.padding(18.dp),
            )
        }
    }
}
