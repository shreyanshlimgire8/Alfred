package com.alfred.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okio.Buffer
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale
import kotlin.concurrent.thread

/**
 * What the phone tells the Alfred backend along with a request: model choices, what you asked Alfred to
 * remember and roughly where you are. Also counts the AI requests made today.
 */
object ClientHints {
    @Volatile private var prefs: SharedPreferences? = null

    private val AI_PATHS = listOf("/chat", "/chat/reply", "/agent/step", "/agent/look", "/transcribe")

    /** The kinds of work that can each have their own model. */
    val TASKS = listOf(
        "chat" to "Everyday chat",
        "hard" to "Coding, maths and planning",
        "phone" to "Phone control",
        "reply" to "Auto chat replies",
    )

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("alfred_hints", Context.MODE_PRIVATE)
        PhoneContext.init(context)
        ChatMemory.app = context.applicationContext
        EventWatch.schedule(context.applicationContext)
        LearnJob.schedule(context.applicationContext)
        refreshLocation(context.applicationContext)
    }

    /** "auto", "fast", "deep" or one Gemini model id. */
    var model: String
        get() = prefs?.getString("model", null) ?: "auto"
        set(value) {
            prefs?.edit()?.putString("model", value)?.apply()
        }

    fun taskModel(task: String): String = prefs?.getString("task_$task", null) ?: "auto"

    fun setTaskModel(task: String, value: String) {
        prefs?.edit()?.putString("task_$task", value)?.apply()
    }

    fun memories(): List<String> =
        prefs?.getString("memory", null)?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()

    private fun saveMemories(items: List<String>) {
        prefs?.edit()?.putString("memory", items.joinToString("\n"))?.apply()
    }

    /** Keeps the newest facts within what a request can carry. */
    fun remember(fact: String) {
        val clean = fact.replace("\n", " ").trim().take(200)
        if (clean.isEmpty()) return
        val items = (memories() - clean + clean).toMutableList()
        while (items.sumOf { it.length + 1 } > 1500) items.removeAt(0)
        saveMemories(items)
    }

    /** Removes the facts that contain [words]. Returns how many went. */
    fun forget(words: String): Int {
        val before = memories()
        val after = before.filterNot { it.contains(words.trim().trimEnd('.'), ignoreCase = true) }
        saveMemories(after)
        return before.size - after.size
    }

    fun dailyLimit(model: String): Int = prefs?.getInt("limit_$model", 0) ?: 0

    fun setDailyLimit(model: String, limit: Int) {
        prefs?.edit()?.putInt("limit_$model", limit)?.apply()
    }

    val city: String get() = prefs?.getString("city", null) ?: ""

    fun requestsToday(): Int =
        if (prefs?.getString("day", null) == LocalDate.now().toString()) prefs?.getInt("count", 0) ?: 0 else 0

    @Synchronized
    private fun count() {
        val next = requestsToday() + 1
        prefs?.edit()?.putString("day", LocalDate.now().toString())?.putInt("count", next)?.apply()
    }

    private fun encoded(text: String) = URLEncoder.encode(text, "UTF-8")

    /** Adds the hints to requests that go to the AI, and to no others. */
    fun decorate(request: Request): Request {
        val path = request.url.encodedPath
        if (AI_PATHS.none { path.endsWith(it) }) return request
        count()
        val builder = request.newBuilder()
            .header("X-Alfred-Model", model)
            .header("X-Alfred-Tasks", TASKS.joinToString(";") { "${it.first}=${taskModel(it.first)}" })
        if (city.isNotEmpty()) builder.header("X-Alfred-City", encoded(city))
        val memory = memories().joinToString("\n")
        if (memory.isNotEmpty()) builder.header("X-Alfred-Memory", encoded(memory))
        val instructions = ChatMemory.app?.let { Projects.instructions(it) }.orEmpty()
        if (instructions.isNotEmpty()) builder.header("X-Alfred-Instructions", encoded(instructions))
        if (path.endsWith("/chat")) {
            val (phone, untrusted) = PhoneContext.forMessage(messageOf(request))
            if (phone.isNotEmpty()) builder.header("X-Alfred-Phone", encoded(phone))
            if (untrusted) builder.header("X-Alfred-Read-Only", "1")
        }
        return builder.build()
    }

    /** The message in a chat request, or nothing if it cannot be read. */
    private fun messageOf(request: Request): String = runCatching {
        val buffer = Buffer()
        request.body?.writeTo(buffer)
        Http.json.parseToJsonElement(buffer.readUtf8()).jsonObject["message"]?.jsonPrimitive?.contentOrNull
    }.getOrNull().orEmpty()

    @SuppressLint("MissingPermission")
    fun refreshLocation(context: Context) {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        runCatching {
            val manager = context.getSystemService(LocationManager::class.java)
            val providers = manager.getProviders(true)
            providers.mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time }?.let { name(context, it) }
            val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { it in providers }
            if (Build.VERSION.SDK_INT >= 30 && provider != null) {
                manager.getCurrentLocation(provider, null, context.mainExecutor) { location ->
                    if (location != null) name(context, location)
                }
            }
        }
    }

    private fun name(context: Context, location: Location) {
        thread {
            runCatching {
                @Suppress("DEPRECATION")
                val address = Geocoder(context, Locale.ENGLISH)
                    .getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()
                val text = listOfNotNull(address?.subLocality, address?.locality, address?.adminArea)
                    .distinct().joinToString(", ")
                if (text.isNotEmpty()) prefs?.edit()?.putString("city", text)?.apply()
            }
        }
    }
}
