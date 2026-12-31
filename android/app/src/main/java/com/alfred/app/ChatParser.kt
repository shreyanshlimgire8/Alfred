package com.alfred.app

/** Reads a WhatsApp "Export chat" text file and strips what should never be stored. */
object ChatParser {
    data class Line(val sender: String, val at: String, val body: String)

    private val HEAD = Regex(
        """^\[?(\d{1,2})[/.](\d{1,2})[/.](\d{2,4}),?\s+(\d{1,2}):(\d{2})(?::\d{2})?[\s\u00A0\u202F]*([AaPp]\.?[Mm]\.?)?\]?\s*(?:[-\u2013]\s)?(.*)$""",
    )
    private val SENSITIVE = Regex("(?i)\\b(otp|one[- ]time|password|passcode|cvv|upi pin|atm pin|pin is)\\b")
    private val LONG_NUMBER = Regex("\\b(?:\\d[ -]?){9,18}\\d\\b")
    private val PAN = Regex("\\b[A-Z]{5}\\d{4}[A-Z]\\b")

    fun redact(text: String): String =
        if (SENSITIVE.containsMatchIn(text)) {
            "[removed: may hold a code or password]"
        } else {
            text.replace(LONG_NUMBER, "[number removed]").replace(PAN, "[id removed]")
        }

    /** Calls [sink] once for every message. Notices such as "X added Y" and left-out media are skipped. */
    fun parse(lines: Sequence<String>, sink: (Line) -> Unit) {
        var sender = ""
        var at = ""
        val body = StringBuilder()
        fun flush() {
            val text = body.toString().trim()
            if (sender.isNotEmpty() && text.isNotEmpty() && text != "<Media omitted>") {
                sink(Line(sender, at, redact(text)))
            }
            sender = ""
            body.setLength(0)
        }
        for (raw in lines) {
            val line = raw.replace("\u200E", "").replace("\u200F", "").removePrefix("\uFEFF")
            val head = HEAD.find(line)
            if (head == null) {
                if (sender.isNotEmpty()) body.append('\n').append(line)
                continue
            }
            flush()
            val (first, second, year, hour, minute, half, rest) = head.destructured
            val colon = rest.indexOf(": ")
            if (colon <= 0 || colon > 60) continue
            var day = first.toInt()
            var month = second.toInt()
            if (month > 12) day = month.also { month = day }
            var h = hour.toInt()
            if (half.isNotEmpty()) h = h % 12 + if (half[0] == 'p' || half[0] == 'P') 12 else 0
            val y = year.toInt().let { if (it < 100) 2000 + it else it }
            at = "%04d-%02d-%02d %02d:%02d".format(java.util.Locale.US, y, month, day, h, minute.toInt())
            sender = rest.substring(0, colon)
            body.append(rest.substring(colon + 2))
        }
        flush()
    }
}
