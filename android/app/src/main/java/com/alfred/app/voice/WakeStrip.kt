package com.alfred.app.voice

/**
 * Removes the wake phrase from the start of what the recogniser heard, so "Hey Alfred, what time is it"
 * becomes "what time is it". The recogniser may hear the name a little differently ("afraid", "Al Fred"), so
 * words are compared by spelling and by their consonants.
 */
object WakeStrip {
    private val GREETINGS = setOf("HEY", "HI", "HELLO", "OK", "OKAY", "HAY", "HEI", "YO")

    private fun letters(s: String) = s.uppercase().filter { it.isLetter() }

    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            }
            previous = current
        }
        return previous[b.length]
    }

    /** The word with its vowels removed (except a first letter), which survives most mis-hearings. */
    private fun skeleton(s: String) = if (s.isEmpty()) s else s.first() + s.drop(1).filter { it !in "AEIOUY" }

    fun similar(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        if (a.length < 3 || b.length < 3) return false
        if (editDistance(a, b) <= maxOf(1, minOf(a.length, b.length) / 4)) return true
        return minOf(a.length, b.length) >= 5 && editDistance(skeleton(a), skeleton(b)) <= 1
    }

    /** [text] without the wake [phrase] at its start, or unchanged if it does not start with it. */
    fun strip(text: String, phrase: String): String {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return ""
        val target = phrase.uppercase().split(" ").map { letters(it) }.filter { it.isNotEmpty() }
        val name = target.lastOrNull() ?: return words.joinToString(" ")
        var i = 0
        if (target.size > 1) {
            val first = letters(words[0])
            if (first in GREETINGS || similar(first, target.first())) i = 1
        }
        val w = letters(words.getOrElse(i) { "" })
        val joined = w + letters(words.getOrElse(i + 1) { "" })
        when {
            w.isNotEmpty() && similar(w, name) -> i += 1
            joined.length > w.length && similar(joined, name) -> i += 2
        }
        return words.drop(i).joinToString(" ")
    }
}
