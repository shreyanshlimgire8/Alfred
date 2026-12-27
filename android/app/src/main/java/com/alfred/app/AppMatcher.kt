// Adapted from judejulius/jarvis (MIT, Copyright (c) 2026 Mohammad Joud Julius). See THIRD_PARTY_NOTICES.md.
package com.alfred.app

/** Finds the installed app a person means: well-known names, the exact label, its start, then small slips. */
object AppMatcher {
    data class App(val label: String, val packageName: String)

    private val KNOWN: List<Pair<List<String>, List<String>>> = listOf(
        listOf("youtube", "you tube", "yt", "yutub", "utube") to listOf("com.google.android.youtube"),
        listOf("youtube music", "yt music") to listOf("com.google.android.apps.youtube.music"),
        listOf("whatsapp", "whats app", "watsapp", "whatsup") to listOf("com.whatsapp", "com.whatsapp.w4b"),
        listOf("instagram", "insta") to listOf("com.instagram.android"),
        listOf("facebook", "fb") to listOf("com.facebook.katana"),
        listOf("chrome", "browser") to listOf("com.android.chrome"),
        listOf("gmail", "mail", "email") to listOf("com.google.android.gm"),
        listOf("maps", "google maps", "map") to listOf("com.google.android.apps.maps"),
        listOf("photos", "gallery") to listOf("com.google.android.apps.photos"),
        listOf("camera") to listOf("com.motorola.camera3", "com.motorola.camera5", "com.google.android.GoogleCamera", "com.android.camera2"),
        listOf("settings", "setting") to listOf("com.android.settings"),
        listOf("phone", "dialer") to listOf("com.google.android.dialer", "com.android.dialer"),
        listOf("messages", "sms") to listOf("com.google.android.apps.messaging"),
        listOf("play store", "playstore") to listOf("com.android.vending"),
        listOf("gpay", "google pay") to listOf("com.google.android.apps.nbu.paisa.user"),
        listOf("phonepe", "phone pe") to listOf("com.phonepe.app"),
        listOf("calculator", "calc") to listOf("com.google.android.calculator"),
        listOf("clock") to listOf("com.google.android.deskclock"),
        listOf("twitter", "x") to listOf("com.twitter.android"),
        listOf("snapchat", "snap") to listOf("com.snapchat.android"),
    )
    private val NOISE = setOf("app", "application", "the", "my")

    private fun norm(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** The one app meant by [query], or null when none or several fit, so that the AI decides. */
    fun match(query: String, installed: List<App>): App? {
        val q = norm(query).split(' ').filter { it.isNotEmpty() && it !in NOISE }.joinToString(" ")
        if (q.isEmpty()) return null
        val joined = q.replace(" ", "")
        val labels = installed.map { it to norm(it.label).replace(" ", "") }
        labels.firstOrNull { it.second == joined }?.let { return it.first }
        for ((names, packages) in KNOWN) {
            if (q in names) {
                return packages.firstNotNullOfOrNull { wanted -> installed.firstOrNull { it.packageName == wanted } }
            }
        }
        if (joined.length < 4) return null
        val starts = labels.filter { it.second.startsWith(joined) }
        if (starts.isNotEmpty()) return starts.map { it.first }.distinctBy { it.packageName }.singleOrNull()
        val allowed = if (joined.length >= 8) 2 else 1
        return labels.filter { editDistance(it.second, joined) <= allowed }
            .map { it.first }.distinctBy { it.packageName }.singleOrNull()
    }

    fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
