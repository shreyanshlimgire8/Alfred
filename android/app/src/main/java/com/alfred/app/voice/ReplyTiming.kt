package com.alfred.app.voice

import android.os.SystemClock

/**
 * Where the time goes between you finishing a sentence and hearing Alfred's answer. Same process, so plain
 * fields are enough. Voice Lab shows the last reply's summary.
 */
object ReplyTiming {
    @Volatile private var endOfSpeechAt = 0L
    @Volatile private var textReadyAt = 0L
    @Volatile private var sentAt = 0L
    @Volatile private var firstWordAt = 0L
    @Volatile private var firstPieceAt = 0L
    @Volatile private var soundAt = 0L

    private fun now() = SystemClock.elapsedRealtime()

    /** The recognizer decided you stopped talking. */
    fun endOfSpeech() {
        endOfSpeechAt = now()
        textReadyAt = 0L
    }

    /** The recognizer returned your words. */
    fun textReady() {
        textReadyAt = now()
    }

    /** The message went to the server. Starts a new measurement. */
    fun sent() {
        sentAt = now()
        firstWordAt = 0L
        firstPieceAt = 0L
        soundAt = 0L
    }

    fun firstWord() {
        if (sentAt != 0L && firstWordAt == 0L) firstWordAt = now()
    }

    fun firstPiece() {
        if (sentAt != 0L && firstPieceAt == 0L) firstPieceAt = now()
    }

    fun sound() {
        if (sentAt != 0L && soundAt == 0L) soundAt = now()
    }

    private fun seconds(ms: Long) = "%.1f s".format(ms / 1000.0)

    fun summary(): String? {
        if (sentAt == 0L) return null
        val parts = ArrayList<String>()
        if (endOfSpeechAt != 0L && textReadyAt >= endOfSpeechAt && sentAt - textReadyAt in 0..3000) {
            parts.add("your words were ready ${seconds(textReadyAt - endOfSpeechAt)} after you stopped talking")
        }
        if (firstWordAt != 0L) parts.add("the first word came ${seconds(firstWordAt - sentAt)} after sending")
        if (firstPieceAt != 0L) parts.add("the first piece to speak was ready ${seconds(firstPieceAt - sentAt)} after sending")
        if (soundAt != 0L) {
            parts.add(
                "sound began ${seconds(soundAt - sentAt)} after sending " +
                    "(${seconds(soundAt - maxOf(firstPieceAt, sentAt))} after the first piece)",
            )
        }
        return if (parts.isEmpty()) "Last reply: waiting for the first word..." else "Last reply: " + parts.joinToString("; ") + "."
    }
}
