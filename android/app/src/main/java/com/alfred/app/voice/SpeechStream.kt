package com.alfred.app.voice

/**
 * Cuts a reply that arrives a few words at a time into pieces to speak as soon as each one is complete,
 * so speech can start while the rest of the reply is still being written.
 *
 * The first piece is cut early (at a comma once there are about ten characters) so speech starts quickly.
 * Later pieces end at the end of a sentence or a line.
 */
class SpeechStreamCutter {
    private val buffer = StringBuilder()
    private var first = true

    /** Adds newly arrived [text]; returns the pieces that are now complete. */
    fun add(text: String): List<String> {
        buffer.append(MARKDOWN.replace(text, ""))
        return drain(final = false)
    }

    /** The reply is finished; returns whatever is left. */
    fun flush(): List<String> = drain(final = true)

    private fun drain(final: Boolean): List<String> {
        val out = ArrayList<String>()
        while (buffer.isNotEmpty()) {
            val end = nextCut(final) ?: break
            // A list bullet at the start of a line is not read aloud.
            val piece = buffer.substring(0, end).replace(SPACES, " ").trim().replace(BULLET, "")
            buffer.delete(0, end)
            if (piece.any { it.isLetterOrDigit() }) {
                out.add(piece)
                first = false
            }
        }
        return out
    }

    /** Where the next piece ends (exclusive), or null if it is not complete yet. */
    private fun nextCut(final: Boolean): Int? {
        val s = buffer.toString()
        val strong = STRONG.findAll(s).map { it.range.last + 1 }.firstOrNull { it >= MIN_SENTENCE }
        var end = strong
        if (first) {
            val weak = WEAK.findAll(s).map { it.range.last + 1 }.firstOrNull { it >= MIN_FIRST_CLAUSE }
            if (weak != null && (end == null || weak < end)) end = weak
        }
        if (end != null) return end
        if (s.length > LONG_RUN) {
            val comma = s.lastIndexOf(", ", CUT_AT)
            val space = s.lastIndexOf(' ', CUT_AT)
            return when {
                comma > 40 -> comma + 1
                space > 40 -> space
                else -> CUT_AT
            }
        }
        return if (final) s.length else null
    }

    private companion object {
        val MARKDOWN = Regex("[*_#`>]")
        val SPACES = Regex("\\s+")
        val BULLET = Regex("^[-\u2022]\\s+")

        /** A sentence ends at . ! ? followed by a space, so decimals like 0.5 stay whole; a line also ends a piece. */
        val STRONG = Regex("[.!?\u2026]+[\"')\\]]*(?=\\s)|\\n")
        val WEAK = Regex("[,;:](?=\\s)")

        const val MIN_SENTENCE = 4
        const val MIN_FIRST_CLAUSE = 10
        const val LONG_RUN = 180
        const val CUT_AT = 160
    }
}
