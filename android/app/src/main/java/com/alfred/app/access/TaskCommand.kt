package com.alfred.app.access

/** Phone tasks that are not done by tapping through the screen straight away. */
sealed class TaskCommand {
    data class Schedule(val date: String, val time: String, val goal: String) : TaskCommand()
    data class Chat(val contact: String, val instructions: String) : TaskCommand()
    object StopChat : TaskCommand()

    companion object {
        private val OPTIONS = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        private val SCHEDULE = Regex("^schedule at (\\d{4}-\\d{2}-\\d{2})[ t](\\d{1,2}:\\d{2}):?\\s+(.+)$", OPTIONS)
        private val CHAT = Regex("^auto[ -]?chat with ([^:]+?)\\s*(?::\\s*(.*))?$", OPTIONS)
        private val STOP = Regex("^stop (the )?auto[ -]?chat.*", OPTIONS)

        /** Null for an ordinary task. */
        fun parse(goal: String): TaskCommand? {
            val text = goal.trim()
            SCHEDULE.find(text)?.destructured?.let { (date, time, task) -> return Schedule(date, time, task.trim()) }
            if (STOP.matches(text)) return StopChat
            CHAT.find(text)?.destructured?.let { (who, how) -> return Chat(who.trim().trimEnd('.'), how.trim()) }
            return null
        }
    }
}
