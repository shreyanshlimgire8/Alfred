package com.alfred.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TurnDetectorTest {
    private fun TurnDetector.feed(vararg pattern: Pair<Boolean, Int>): List<TurnDetector.Event> =
        pattern.flatMap { (speech, chunks) -> List(chunks) { onChunk(speech, 32) } }

    @Test
    fun shortNoiseBlipDoesNotStartATurn() {
        val d = TurnDetector(minSpeechMs = 200)
        val events = d.feed(false to 5, true to 3, false to 5, true to 3, false to 5)
        assertTrue(events.none { it == TurnDetector.Event.SPEECH_STARTED })
    }

    @Test
    fun sustainedSpeechStartsAndSilenceEndsTheTurn() {
        val d = TurnDetector(minSpeechMs = 200, endSilenceMs = 900)
        val events = d.feed(true to 10, false to 40)
        assertEquals(1, events.count { it == TurnDetector.Event.SPEECH_STARTED })
        assertEquals(1, events.count { it == TurnDetector.Event.SPEECH_ENDED })
        assertTrue(events.indexOf(TurnDetector.Event.SPEECH_STARTED) < events.indexOf(TurnDetector.Event.SPEECH_ENDED))
    }

    @Test
    fun aShortPauseDoesNotEndTheTurn() {
        val d = TurnDetector(minSpeechMs = 200, endSilenceMs = 900)
        // 0.5 s pause (16 chunks of 32 ms) in the middle of a sentence
        val events = d.feed(true to 10, false to 16, true to 10, false to 5)
        assertTrue(events.none { it == TurnDetector.Event.SPEECH_ENDED })
    }

    @Test
    fun silenceAloneTimesOut() {
        val d = TurnDetector(noSpeechTimeoutMs = 1000)
        val events = d.feed(false to 40)
        assertTrue(events.contains(TurnDetector.Event.NO_SPEECH_TIMEOUT))
    }

    @Test
    fun veryLongSpeechIsCutOff() {
        val d = TurnDetector(maxTurnMs = 2000)
        val events = d.feed(true to 100)
        assertTrue(events.contains(TurnDetector.Event.MAX_LENGTH))
    }

    @Test
    fun resetStartsFresh() {
        val d = TurnDetector(minSpeechMs = 100)
        d.feed(true to 10)
        d.reset()
        assertEquals(TurnDetector.Event.NONE, d.onChunk(false, 32))
    }
}

class ModelFilesTest {
    @Test
    fun archivePathsCannotEscapeTheInstallFolder() {
        val root = Files.createTempDirectory("models").toFile()
        assertNotNull(safeChild(root, "model.onnx"))
        assertNotNull(safeChild(root, "dict/jieba/words.txt"))
        assertNull(safeChild(root, "../evil.sh"))
        assertNull(safeChild(root, "a/../../evil.sh"))
        root.deleteRecursively()
    }

    @Test
    fun checksumsAreLowercaseHex() {
        assertEquals("00ff10", hex(byteArrayOf(0, -1, 16)))
    }

    @Test
    fun catalogIsPinnedToChecksummedFiles() {
        VoiceModels.all.forEach { spec ->
            assertEquals("${spec.id} checksum", 64, spec.sha256.length)
            assertTrue("${spec.id} url", spec.url.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/"))
            assertTrue("${spec.id} size", spec.downloadBytes > 0)
        }
    }

    @Test
    fun speechModelKeepsOnlyTheCompactFiles() {
        val keep = VoiceModels.ASR.include
        assertTrue(keep("encoder-epoch-99-avg-1.int8.onnx"))
        assertTrue(keep("tokens.txt"))
        assertTrue(!keep("encoder-epoch-99-avg-1.onnx"))
        assertTrue(!keep("test_wavs/0.wav"))
    }
}
