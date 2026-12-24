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
import okhttp3.Request
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale
import kotlin.concurrent.thread

/**
 * What the phone tells the Alfred backend along with a request: the chosen model mode and roughly where you
 * are. Also counts the AI requests made today.
 */
object ClientHints {
    @Volatile private var prefs: SharedPreferences? = null

    private val AI_PATHS = listOf("/chat", "/chat/reply", "/agent/step", "/transcribe")

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("alfred_hints", Context.MODE_PRIVATE)
        refreshLocation(context.applicationContext)
    }

    /** "auto", "fast", "deep" or one Gemini model id. */
    var model: String
        get() = prefs?.getString("model", null) ?: "auto"
        set(value) {
            prefs?.edit()?.putString("model", value)?.apply()
        }

    val city: String get() = prefs?.getString("city", null) ?: ""

    fun requestsToday(): Int =
        if (prefs?.getString("day", null) == LocalDate.now().toString()) prefs?.getInt("count", 0) ?: 0 else 0

    @Synchronized
    private fun count() {
        val next = requestsToday() + 1
        prefs?.edit()?.putString("day", LocalDate.now().toString())?.putInt("count", next)?.apply()
    }

    /** Adds the hints to requests that go to the AI, and to no others. */
    fun decorate(request: Request): Request {
        val path = request.url.encodedPath
        if (AI_PATHS.none { path.endsWith(it) }) return request
        count()
        val builder = request.newBuilder().header("X-Alfred-Model", model)
        if (city.isNotEmpty()) builder.header("X-Alfred-City", URLEncoder.encode(city, "UTF-8"))
        return builder.build()
    }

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
