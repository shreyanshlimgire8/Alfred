package com.alfred.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.CalendarContract
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val IDEAS = listOf(
    "Brief me" to "Brief me",
    "Plan my day" to "Look at my calendar and plan my day",
    "Show me how" to "Show me how to ",
    "Teach me something" to "Teach me something interesting in one minute",
    "Quiz me" to "Quiz me on general knowledge, one question at a time",
    "Help me write" to "Help me write ",
)

/** The first screen: an orb to talk to, and what today actually looks like. */
@Composable
fun Home(title: String, actions: ChatActions, onText: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val weather by produceState<String?>(null) { value = withContext(Dispatchers.IO) { Today.weather(context) } }
    val event by produceState<String?>(null) { value = withContext(Dispatchers.IO) { Today.nextEvent(context) } }
    val unread by produceState<String?>(null) { value = withContext(Dispatchers.IO) { Today.unread(context) } }
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) { entrance.animateTo(1f, tween(650)) }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            title, fontFamily = Serif, fontSize = 32.sp, lineHeight = 38.sp, color = Manor.Ivory,
            textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 22.dp),
        )
        Orb(actions.talk)
        Text("Tap to talk", color = Manor.Muted, fontSize = 13.sp)
        Column(
            Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp).graphicsLayer {
                alpha = entrance.value
                translationY = (1f - entrance.value) * 80f
            },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DayCard(Icons24.SUN, "Weather", weather ?: "Tap to ask") { actions.send("What is the weather today?") }
            DayCard(Icons24.GUIDE, "Next up", event ?: "Tap to check your calendar") {
                actions.send("What is on my calendar?")
            }
            DayCard(Icons24.TALK, "Notifications", unread ?: "Tap to hear what you missed") {
                actions.send("What did I miss? Read my notifications")
            }
        }
        Row(
            Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Suggestion("Look at something", actions.camera)
            IDEAS.forEach { (label, words) ->
                Suggestion(label) { if (words.endsWith(" ")) onText(words) else actions.send(words) }
            }
        }
    }
}

@Composable
private fun Orb(onTap: () -> Unit) {
    val motion = rememberInfiniteTransition(label = "orb")
    val turn by motion.animateFloat(0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "turn")
    val ripple by motion.animateFloat(0f, 1f, infiniteRepeatable(tween(2800, easing = LinearEasing)), label = "ripple")
    val breath by motion.animateFloat(0.92f, 1.06f, infiniteRepeatable(tween(2400), RepeatMode.Reverse), label = "breath")
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.9f else 1f, label = "press")
    Box(
        Modifier.padding(vertical = 4.dp).size(216.dp).graphicsLayer { scaleX = press; scaleY = press }
            .clip(CircleShape)
            .clickable(interactionSource = touch, indication = null, onClick = onTap)
            .semantics { contentDescription = "Talk to Alfred" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f
            drawCircle(Brush.radialGradient(listOf(Color(0x55E6CBA0), Color.Transparent), radius = r * breath), r)
            for (i in 0..1) {
                val p = (ripple + i * 0.5f) % 1f
                drawCircle(Manor.Gold.copy(alpha = (1f - p) * 0.35f), r * (0.55f + 0.45f * p), style = Stroke(2f))
            }
            rotate(turn) {
                drawCircle(
                    Brush.sweepGradient(listOf(Color.Transparent, Manor.Gold, Color.Transparent, Color(0x88F3DFBB), Color.Transparent)),
                    r * 0.6f, style = Stroke(5.dp.toPx()),
                )
            }
            drawCircle(Brush.radialGradient(listOf(Color(0xFF26231F), Color(0xFF121212)), radius = r * 0.56f), r * 0.56f)
        }
        Monogram(64.dp)
    }
}

@Composable
private fun DayCard(icon: String, label: String, value: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Manor.Panel).border(1.dp, Manor.Hairline, shape)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, Manor.Gold, 20.dp)
        Column(Modifier.padding(start = 14.dp)) {
            Text(label, color = Manor.Muted, fontSize = 12.sp)
            Text(value, color = Manor.Ivory, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** What the cards show. Each returns null when the phone has not allowed it. */
private object Today {
    private var cached: String? = null
    private var cachedAt = 0L

    /** From open-meteo.com, which is sent the location rounded to about a kilometre. */
    @SuppressLint("MissingPermission")
    fun weather(context: Context): String? {
        if (System.currentTimeMillis() - cachedAt < 30 * 60_000) return cached
        if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        return runCatching {
            val manager = context.getSystemService(LocationManager::class.java)
            val place = manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it) }
                .maxByOrNull { it.time } ?: return null
            val url = String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=temperature_2m,weather_code",
                place.latitude, place.longitude,
            )
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val now = Http.json.parseToJsonElement(body).jsonObject.getValue("current").jsonObject
            val degrees = now.getValue("temperature_2m").jsonPrimitive.content.toDouble().roundToInt()
            val sky = when (now.getValue("weather_code").jsonPrimitive.content.toInt()) {
                0 -> "clear"
                1, 2 -> "partly cloudy"
                3 -> "overcast"
                45, 48 -> "foggy"
                in 51..67, in 80..82 -> "rain"
                in 71..77, 85, 86 -> "snow"
                else -> "thunderstorms"
            }
            "$degrees\u00B0C, $sky"
        }.getOrNull()?.also {
            cached = it
            cachedAt = System.currentTimeMillis()
        }
    }

    fun nextEvent(context: Context): String? {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            val now = System.currentTimeMillis()
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, now)
                ContentUris.appendId(it, now + 48L * 60 * 60 * 1000)
            }.build()
            var found = "Nothing in the next two days"
            context.contentResolver.query(
                uri,
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN),
                CalendarContract.Instances.ALL_DAY + "=0 AND " + CalendarContract.Instances.BEGIN + ">=" + now,
                null,
                CalendarContract.Instances.BEGIN + " ASC",
            )?.use {
                if (it.moveToFirst()) {
                    val time = Instant.ofEpochMilli(it.getLong(1)).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("EEE h:mm a", Locale.ENGLISH))
                    found = "$time, ${it.getString(0) ?: "Untitled"}"
                }
            }
            found
        }.getOrNull()
    }

    /** Only a count and app names, worked out on the phone. */
    fun unread(context: Context): String? {
        val service = AlfredNotificationService.instance ?: return null
        return runCatching {
            val waiting = service.activeNotifications.orEmpty().filter {
                it.packageName != context.packageName && !it.isOngoing &&
                    it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                    !it.notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
            }
            if (waiting.isEmpty()) return@runCatching "All caught up"
            val pm = context.packageManager
            val apps = waiting.map { it.packageName }.distinct().take(3).map { name ->
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(name, 0)).toString() }.getOrDefault(name)
            }
            "${waiting.size} waiting: ${apps.joinToString(", ")}"
        }.getOrNull()
    }
}
