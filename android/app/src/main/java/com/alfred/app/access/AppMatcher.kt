package com.alfred.app.access

data class AppEntry(val label: String, val packageName: String)

/** Finds the installed app a spoken name means, forgiving of how speech recognition spells it. */
object AppMatcher {
    private val ALIASES = mapOf(
        "insta" to "instagram", "yt" to "youtube", "whats app" to "whatsapp", "wa" to "whatsapp",
        "fb" to "facebook", "gmail" to "gmail", "mail" to "gmail", "maps" to "maps", "map" to "maps",
        "settings" to "settings", "setting" to "settings", "camera" to "camera", "photos" to "photos",
        "gallery" to "gallery", "chrome" to "chrome", "browser" to "chrome", "music" to "music",
        "clock" to "clock", "calculator" to "calculator", "contacts" to "contacts", "phone" to "phone",
        "messages" to "messages", "sms" to "messages", "play store" to "play store", "store" to "play store",
    )

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }

    private fun score(query: String, entry: AppEntry): Int {
        val label = norm(entry.label)
        val pkg = entry.packageName.lowercase()
        if (label.isEmpty() || query.isEmpty()) return 0
        return when {
            label == query -> 100
            label.startsWith(query) -> 85 - minOf(20, label.length - query.length)
            query.startsWith(label) && label.length >= 3 -> 75
            label.contains(query) && query.length >= 3 -> 65
            query.length >= 5 && distance(label, query) <= maxOf(1, query.length / 5) -> 60
            pkg.split('.').any { it == query } -> 55
            else -> 0
        }
    }

    /** The best match for [spoken], or null when nothing is a convincing match. */
    fun best(spoken: String, apps: List<AppEntry>): AppEntry? {
        val cleaned = spoken.lowercase().replace(Regex("^(the|my)\\s+"), "").replace(Regex("\\s+app$"), "").trim()
        val query = norm(ALIASES[cleaned] ?: cleaned)
        if (query.isEmpty()) return null
        return apps.map { it to score(query, it) }
            .filter { it.second >= 55 }
            .maxByOrNull { it.second }?.first
    }
}
