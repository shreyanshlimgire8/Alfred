package com.alfred.app.access

/** Works out which option a spoken answer means. */
object VoiceChoice {
    /** [option] is null when the answer was to cancel. */
    class Answer(val option: String?)

    private val CANCEL = Regex("\\b(cancel|never ?mind|stop|forget it)\\b")
    private val DONT_ASK = Regex("\\b(don'?t|do not|stop) ask(ing)?\\b")
    private val NO = Regex("\\b(no|nope|nah|nahi|don'?t|do not)\\b")
    private val YES = Regex("\\b(yes|yeah|yep|yup|sure|okay|ok|send it|do it|go ahead|confirm|haan)\\b")
    private val ORDINALS = listOf("first", "second", "third", "fourth")

    /** Null if it is not clear what was meant, so Alfred keeps listening. */
    fun match(heard: String, options: List<String>): Answer? {
        val said = heard.lowercase().trim().trimEnd('.', '!', '?')
        if (said.isEmpty()) return null
        options.firstOrNull { it.lowercase() == said }?.let { return Answer(it) }
        if (DONT_ASK.containsMatchIn(said)) {
            options.firstOrNull { it.contains("don't ask", ignoreCase = true) }?.let { return Answer(it) }
        }
        if (CANCEL.containsMatchIn(said)) return Answer(null)
        val yes = options.firstOrNull { it.equals("yes", ignoreCase = true) }
        val no = options.firstOrNull { it.equals("no", ignoreCase = true) }
        if (yes != null && no != null) {
            // "No" wins over "yes": sending something by mistake is worse than asking again.
            if (NO.containsMatchIn(said)) return Answer(no)
            return if (YES.containsMatchIn(said)) Answer(yes) else null
        }
        val named = options.filter { said.contains(it.lowercase()) || (said.length >= 3 && it.lowercase().contains(said)) }
        if (named.size == 1) return Answer(named[0])
        val place = ORDINALS.indexOfFirst { said.contains(it) }
        return if (place in options.indices) Answer(options[place]) else null
    }
}
