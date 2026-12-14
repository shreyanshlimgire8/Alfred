package com.alfred.app.voice

/**
 * Decides when you have started and finished speaking, from per-chunk voice detection results.
 *
 * Hysteresis: a turn only starts after [minSpeechMs] of continuous speech (so a door slam or a cough
 * does not count), and only ends after [endSilenceMs] of silence (so a thinking pause does not cut
 * you off). A turn ends exactly once: after SPEECH_ENDED, NO_SPEECH_TIMEOUT or MAX_LENGTH every
 * further chunk returns NONE until [reset]. Pure logic, no Android, so it is unit tested.
 */
class TurnDetector(
    private val minSpeechMs: Int = 200,
    private val endSilenceMs: Int = 900,
    private val maxTurnMs: Int = 20_000,
    private val noSpeechTimeoutMs: Int = 8_000,
) {
    enum class Event { NONE, SPEECH_STARTED, SPEECH_ENDED, NO_SPEECH_TIMEOUT, MAX_LENGTH }

    private var speechMs = 0
    private var silenceMs = 0
    private var totalMs = 0
    private var started = false
    private var finished = false

    fun reset() {
        speechMs = 0
        silenceMs = 0
        totalMs = 0
        started = false
        finished = false
    }

    fun onChunk(isSpeech: Boolean, chunkMs: Int): Event {
        if (finished) return Event.NONE
        totalMs += chunkMs
        if (!started) {
            if (isSpeech) speechMs += chunkMs else speechMs = 0
            if (speechMs >= minSpeechMs) {
                started = true
                silenceMs = 0
                return Event.SPEECH_STARTED
            }
            if (totalMs >= noSpeechTimeoutMs) return finish(Event.NO_SPEECH_TIMEOUT)
            return Event.NONE
        }
        if (isSpeech) silenceMs = 0 else silenceMs += chunkMs
        return when {
            silenceMs >= endSilenceMs -> finish(Event.SPEECH_ENDED)
            totalMs >= maxTurnMs -> finish(Event.MAX_LENGTH)
            else -> Event.NONE
        }
    }

    private fun finish(event: Event): Event {
        finished = true
        return event
    }
}
