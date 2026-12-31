package com.alfred.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatParserTest {
    private fun parse(text: String): List<ChatParser.Line> {
        val out = ArrayList<ChatParser.Line>()
        ChatParser.parse(text.lineSequence()) { out.add(it) }
        return out
    }

    @Test
    fun readsAndroidExportWithSecondLines() {
        val lines = parse(
            "31/12/26, 1:20\u202Fpm - Messages are end-to-end encrypted.\n" +
                "31/12/26, 1:20\u202Fpm - Aarav: see you\nat five\n" +
                "31/12/26, 12:05 am - Me: <Media omitted>\n" +
                "1/1/27, 12:05 am - Me: happy new year",
        )
        assertEquals(2, lines.size)
        assertEquals(ChatParser.Line("Aarav", "2026-12-31 13:20", "see you\nat five"), lines[0])
        assertEquals("2027-01-01 00:05", lines[1].at)
    }

    @Test
    fun readsBracketedExport() {
        val lines = parse("[05/03/2025, 18:04:09] Riya: hello")
        assertEquals(ChatParser.Line("Riya", "2025-03-05 18:04", "hello"), lines.single())
    }

    @Test
    fun stripsSecrets() {
        assertEquals("[removed: may hold a code or password]", ChatParser.redact("your OTP is 4821"))
        assertEquals("card [number removed] ok", ChatParser.redact("card 4111 1111 1111 1111 ok"))
        assertEquals("meet at 5", ChatParser.redact("meet at 5"))
    }
}
