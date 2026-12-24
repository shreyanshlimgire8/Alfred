package com.alfred.app.voice

/** While Alfred talks the microphone also hears him, so what is heard is compared with what he is saying. */
object EchoFilter {
    private val STOP = setOf("stop", "wait", "alfred", "cancel", "enough")
    private val WORD = Regex("[\\p{L}\\p{N}']+")

    private fun words(s: String): List<String> = WORD.findAll(s.lowercase()).map { it.value }.toList()

    /** True if [heard] is the owner talking, not an echo of [spoken]. */
    fun isUser(heard: String, spoken: String): Boolean {
        val said = words(heard)
        if (said.isEmpty()) return false
        val own = words(spoken).toSet()
        val fresh = said.filter { it !in own }
        if (fresh.any { it in STOP }) return true
        return fresh.size >= 3 && fresh.size * 2 > said.size
    }

    /** [heard] without a run of Alfred's own words at its start. */
    fun withoutEcho(heard: String, spoken: String): String {
        val own = words(spoken).toSet()
        val parts = heard.trim().split(Regex("\\s+"))
        val echo = parts.takeWhile { part -> words(part).all { it in own } }.size
        return if (echo >= 3 && echo < parts.size) parts.drop(echo).joinToString(" ") else heard.trim()
    }
}
