package com.alfred.app.voice

/**
 * Turns digits, times, money and a few symbols into words, because the voice does not say them. Everything
 * else in the text is left alone.
 */
object NumberWords {
    private val ONES = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
        "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val TENS = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val SCALES = arrayOf("", " thousand", " million", " billion", " trillion")

    private val CURRENCY = Regex("([$\u00A3\u20AC\u20B9])(\\d[\\d,]*(?:\\.\\d+)?)")
    private val TIME = Regex("\\b(\\d{1,2}):(\\d{2})(?:\\s*([AaPp])\\.?[Mm]\\.?)?(?![\\d:])")
    private val NUMBER = Regex("\\d+(?:,\\d{3})*(?:\\.\\d+)*(?:%|(?:st|nd|rd|th)(?![A-Za-z]))?")

    fun speak(text: String): String {
        if (text.none { it.isDigit() } && text.none { it == '&' || it == '+' }) return text
        var t = text
        t = CURRENCY.replace(t) { m ->
            val name = when (m.groupValues[1]) {
                "$" -> "dollars"
                "\u00A3" -> "pounds"
                "\u20AC" -> "euros"
                else -> "rupees"
            }
            m.groupValues[2] + " " + name
        }
        t = TIME.replace(t) { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            if (h > 24 || min > 59) {
                m.value
            } else {
                val hour = integer(h.toLong())
                val minutes = when {
                    min == 0 -> if (m.groupValues[3].isEmpty()) "o clock" else ""
                    min < 10 -> "oh " + integer(min.toLong())
                    else -> integer(min.toLong())
                }
                val marker = m.groupValues[3].uppercase().let { if (it.isEmpty()) "" else "$it M" }
                listOf(hour, minutes, marker).filter { it.isNotEmpty() }.joinToString(" ")
            }
        }
        t = NUMBER.replace(t) { m -> number(m.value) }
        t = t.replace(" & ", " and ").replace(" + ", " plus ")
        return t
    }

    private fun number(raw: String): String {
        var s = raw
        val percent = s.endsWith("%")
        if (percent) s = s.dropLast(1)
        val ordinal = Regex("(st|nd|rd|th)$").find(s)?.also { s = s.dropLast(2) } != null
        val withCommas = s.contains(',')
        s = s.replace(",", "")
        val parts = s.split('.')
        val spoken = when {
            parts.size > 2 -> parts.joinToString(" dot ") { digitsOrNumber(it) }
            parts.size == 2 -> digitsOrNumber(parts[0]) + " point " + parts[1].map { ONES[it - '0'] }.joinToString(" ")
            else -> digitsOrNumber(s, plain = !withCommas)
        }
        var out = if (ordinal) ordinalOf(spoken) else spoken
        if (percent) out += " percent"
        return out
    }

    /** A whole number as words; long numbers and ones with leading zeros (phone numbers) digit by digit. */
    private fun digitsOrNumber(d: String, plain: Boolean = false): String {
        if (d.isEmpty()) return ""
        // Written without commas, eight or more digits is a phone or account number: say each digit.
        if (d.length > 12 || (d.length > 1 && d.startsWith("0")) || (plain && d.length >= 8)) {
            return d.map { ONES[it - '0'] }.joinToString(" ")
        }
        val n = d.toLong()
        if (plain && d.length == 4 && n in 1100..2099 && n !in 2000..2009) {
            val hi = (n / 100).toInt()
            val lo = (n % 100).toInt()
            return if (lo == 0) integer(hi.toLong()) + " hundred" else integer(hi.toLong()) + " " +
                (if (lo < 10) "oh " else "") + integer(lo.toLong())
        }
        return integer(n)
    }

    fun integer(n: Long): String {
        if (n < 20) return ONES[n.toInt()]
        if (n < 100) return TENS[(n / 10).toInt()] + if (n % 10 == 0L) "" else " " + ONES[(n % 10).toInt()]
        if (n < 1000) {
            return ONES[(n / 100).toInt()] + " hundred" + if (n % 100 == 0L) "" else " and " + integer(n % 100)
        }
        var rest = n
        var scale = 0
        val groups = ArrayList<String>()
        while (rest > 0 && scale < SCALES.size) {
            val chunk = (rest % 1000).toInt()
            if (chunk != 0) groups.add(0, integer(chunk.toLong()) + SCALES[scale])
            rest /= 1000
            scale++
        }
        return groups.joinToString(" ")
    }

    private fun ordinalOf(words: String): String {
        val cut = words.lastIndexOf(' ')
        val head = if (cut >= 0) words.substring(0, cut + 1) else ""
        val last = words.substring(cut + 1)
        val ord = when (last) {
            "one" -> "first"
            "two" -> "second"
            "three" -> "third"
            "five" -> "fifth"
            "eight" -> "eighth"
            "nine" -> "ninth"
            "twelve" -> "twelfth"
            else -> if (last.endsWith("y")) last.dropLast(1) + "ieth" else last + "th"
        }
        return head + ord
    }
}
