package com.alfred.app.voice

// Adapted from the Jarvis project (https://github.com/judejulius/jarvis, commit 746f3a4):
// voice/SpeechPacer.kt and voice/SpeechChunks.kt. MIT licence, Copyright (c) 2026 Mohammad Joud Julius.
// See THIRD_PARTY_NOTICES.md in the repository root for the licence text.

private fun nowMs() = System.nanoTime() / 1_000_000

/** How fast the voice makes speech on this phone. Learnt while it speaks and kept between replies. */
internal class VoiceSpeed {
    /** Time to make one character of text, in milliseconds. 0 until it has been measured. */
    @Volatile var msPerChar = 0f
        private set

    /** Time to make speech divided by how long that speech lasts. Above 1, the voice can't keep up. 0 until measured. */
    @Volatile var realTimeFactor = 0f
        private set

    fun record(chars: Int, computeMs: Long, audioMs: Long) {
        // Very short pieces are mostly fixed cost and say little about longer ones.
        if (chars < MIN_CHARS || audioMs <= 0) return
        msPerChar = blend(msPerChar, computeMs.toFloat() / chars)
        realTimeFactor = blend(realTimeFactor, computeMs.toFloat() / audioMs)
    }

    private fun blend(old: Float, new: Float) = if (old == 0f) new else old * 0.6f + new * 0.4f

    private companion object {
        const val MIN_CHARS = 15
    }
}

/**
 * Decides how much text to give the voice next, for one utterance.
 *
 * The first piece is short, so the voice starts soon. After that a piece may only be as long as the voice
 * can make before the speech already waiting runs out: a longer one would leave a silence while it is made.
 * On a fast phone the pieces grow to [max]. On a phone that makes speech slower than it plays they stay
 * short, so the pauses that can't be avoided are brief and fall at commas and full stops.
 */
internal class SpeechPacer(
    private val speed: VoiceSpeed,
    private val first: Int,
    private val max: Int,
    val now: () -> Long = ::nowMs,
) {
    private var playing = false
    private var playEnd = 0L
    private var waitingMs = 0L // speech made before playback began
    private var started = false

    /** Call when the speaker begins to play this utterance. */
    @Synchronized fun startPlaying() {
        if (playing) return
        playing = true
        playEnd = now() + waitingMs
    }

    /** The most characters the next piece should have. */
    @Synchronized fun nextLimit(): Int {
        if (!started) {
            started = true
            return first
        }
        val floor = minOf(SHORT_PIECE, max)
        val cost = speed.msPerChar
        if (cost <= 0f) return floor
        val ahead = if (playing) playEnd - now() else waitingMs // how much speech is made but not yet heard
        return (ahead * HEADROOM / cost).toInt().coerceIn(floor, max)
    }

    /** Call when [audioMs] of speech has been handed to the speaker. */
    @Synchronized fun emitted(audioMs: Long) {
        if (playing) playEnd = maxOf(playEnd, now()) + audioMs else waitingMs += audioMs
    }

    /** Call when a piece of [chars] characters took [computeMs] of work and gave [audioMs] of speech. */
    fun made(chars: Int, computeMs: Long, audioMs: Long) = speed.record(chars, computeMs, audioMs)

    private companion object {
        /** The piece size when the voice is behind: long enough to reach a comma in most sentences. */
        const val SHORT_PIECE = 60

        /** Use this share of the time available, as how long a piece takes varies. */
        const val HEADROOM = 0.8f
    }
}

/**
 * Makes the speech for [text] piece by piece, each piece sized by [pacer] and made by [make].
 * [make] hands its audio (at [sampleRate]) to the function it is given, which passes it to [out];
 * both return false once the speech is no longer wanted, and making then stops.
 */
internal fun makePaced(
    text: String,
    pacer: SpeechPacer,
    sampleRate: Int,
    out: (FloatArray) -> Boolean,
    make: (piece: String, emit: (FloatArray) -> Boolean) -> Unit,
) {
    var rest = text.trim()
    var wanted = true
    while (wanted && rest.isNotEmpty()) {
        val (piece, after) = SpeechChunks.take(rest, pacer.nextLimit())
        rest = after
        var waitedMs = 0L // time spent inside [out], which isn't the voice's work
        var audioMs = 0L
        val t0 = pacer.now()
        make(piece) { samples ->
            val t = pacer.now()
            val ms = samples.size * 1000L / sampleRate
            audioMs += ms
            pacer.emitted(ms)
            wanted = out(samples)
            waitedMs += pacer.now() - t
            wanted
        }
        pacer.made(piece.length, pacer.now() - t0 - waitedMs, audioMs)
    }
}

/**
 * Cuts a reply into pieces an on-device voice can make quickly. A piece ends at the end of a sentence when
 * one fits, otherwise at a comma, otherwise at a space.
 */
object SpeechChunks {
    /** A sentence ends at . ! ? followed by a space, so decimals like 0.5 stay whole. */
    private val SENTENCE = Regex(".+?(?:[.!?…]+[\"')\\]]*(?=\\s|$)|$)\\s*", RegexOption.DOT_MATCHES_ALL)

    /**
     * The next piece of [text], at most [limit] characters, and what is left after it. Takes as many whole
     * sentences as fit; if not even the first fits, it is cut at a comma or a space.
     */
    fun take(text: String, limit: Int): Pair<String, String> {
        val rest = text.trim()
        if (rest.length <= limit) return rest to ""
        var end = 0
        for (sentence in SENTENCE.findAll(rest)) {
            val stop = sentence.range.first + sentence.value.trimEnd().length
            if (stop > limit) break
            end = stop
        }
        if (end == 0) end = cutPoint(rest, limit)
        return rest.substring(0, end).trim() to rest.substring(end).trim()
    }

    /** Where to cut [s] so the first part is at most [limit] long: at a comma if there is one, else a space. */
    private fun cutPoint(s: String, limit: Int): Int {
        val head = s.substring(0, minOf(s.length, limit + 1))
        val clause = maxOf(head.lastIndexOf(", "), head.lastIndexOf("; "), head.lastIndexOf(": "))
        if (clause >= limit / 3.0) return clause + 1
        val space = head.lastIndexOf(' ')
        return if (space > 0) space else limit
    }
}
