package com.alfred.app.access

/** Phone tasks that are not done by tapping through the screen straight away. */
sealed class TaskCommand {
    data class Schedule(val date: String, val time: String, val goal: String) : TaskCommand()
    data class Chat(val contact: String, val instructions: String) : TaskCommand()
    object StopChat : TaskCommand()
    data class CallSay(val contact: String, val message: String) : TaskCommand()
    data class AudioMessage(val contact: String, val message: String) : TaskCommand()
    data class Remember(val fact: String) : TaskCommand()
    data class Forget(val words: String) : TaskCommand()

    companion object {
        private val OPTIONS = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        private val SCHEDULE = Regex("^schedule at (\\d{4}-\\d{2}-\\d{2})[ t](\\d{1,2}:\\d{2}):?\\s+(.+)$", OPTIONS)
        private val CHAT = Regex("^auto[ -]?chat with ([^:]+?)\\s*(?::\\s*(.*))?$", OPTIONS)
        private val STOP = Regex("^stop (the )?auto[ -]?chat.*", OPTIONS)
        private val REMEMBER = Regex("^remember:\\s*(.+)$", OPTIONS)
        private val FORGET = Regex("^forget:\\s*(.+)$", OPTIONS)

        private val CALL_SAY = Regex(
            "^(?:call and say to |(?:call|phone|ring) (?=[^:]+? and (?:tell|say)))([^:]+?)" +
                "(?:\\s+and (?:tell|say(?: to)?)(?: him| her| them)?(?: that)?\\s*:?|\\s*:)\\s*(.+)$",
            OPTIONS,
        )
        private val AUDIO = Regex("^audio message to ([^:]+?)\\s*:\\s*(.+)$", OPTIONS)

        /** Null for an ordinary task. */
        fun parse(goal: String): TaskCommand? {
            val text = goal.trim()
            SCHEDULE.find(text)?.destructured?.let { (date, time, task) -> return Schedule(date, time, task.trim()) }
            REMEMBER.find(text)?.destructured?.let { (fact) -> return Remember(fact.trim()) }
            FORGET.find(text)?.destructured?.let { (words) -> return Forget(words.trim()) }
            CALL_SAY.find(text)?.destructured?.let { (who, words) -> return CallSay(who.trim(), words.trim()) }
            AUDIO.find(text)?.destructured?.let { (who, words) -> return AudioMessage(who.trim(), words.trim()) }
            if (STOP.matches(text)) return StopChat
            CHAT.find(text)?.destructured?.let { (who, how) -> return Chat(who.trim().trimEnd('.'), how.trim()) }
            return null
        }
    }
}
