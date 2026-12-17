package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechChunksTest {
    @Test
    fun shortTextIsOnePiece() {
        assertEquals("Hi there." to "", SpeechChunks.take("Hi there.", 40))
    }

    @Test
    fun takesWholeSentencesThatFit() {
        val (piece, rest) = SpeechChunks.take(
            "Good evening, Master Wayne. Shall I prepare the car, or would you prefer a quiet night in?",
            40,
        )
        assertEquals("Good evening, Master Wayne.", piece)
        assertEquals("Shall I prepare the car, or would you prefer a quiet night in?", rest)
    }

    @Test
    fun cutsALongSentenceAtAComma() {
        val (piece, rest) = SpeechChunks.take("One two three, four five six seven eight nine ten eleven twelve thirteen.", 30)
        assertEquals("One two three,", piece)
        assertTrue(rest.startsWith("four five"))
    }

    @Test
    fun decimalsAreNotSentenceEnds() {
        val (piece, _) = SpeechChunks.take("It is 0.5 degrees warmer today than it was yesterday, I believe.", 20)
        assertTrue(piece.length <= 20)
    }

    @Test
    fun pacerStartsShortThenGrowsWithTimeInHand() {
        val speed = VoiceSpeed()
        speed.record(chars = 60, computeMs = 1_000, audioMs = 4_000) // a fast voice: 4 times real time
        var clock = 0L
        val pacer = SpeechPacer(speed, first = 40, max = 150, now = { clock })
        pacer.startPlaying()
        assertEquals(40, pacer.nextLimit())
        pacer.emitted(4_000)
        // 4 s of speech is waiting, a character costs about 17 ms, so a long piece fits.
        assertTrue(pacer.nextLimit() > 100)
    }

    @Test
    fun pacerKeepsPiecesShortWhenTheVoiceIsBehind() {
        val speed = VoiceSpeed()
        speed.record(chars = 60, computeMs = 6_000, audioMs = 3_000) // twice as slow as playback
        var clock = 0L
        val pacer = SpeechPacer(speed, first = 40, max = 150, now = { clock })
        pacer.startPlaying()
        pacer.nextLimit()
        assertEquals(60, pacer.nextLimit()) // nothing waiting, so the short floor
    }
}
