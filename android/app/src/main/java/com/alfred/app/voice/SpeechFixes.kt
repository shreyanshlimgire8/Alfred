package com.alfred.app.voice

import java.io.File

/** Knows which words the voice can say. The voice silently skips a word that is not in its dictionary. */
interface WordList {
    fun has(word: String): Boolean
}

class SetWordList(private val words: Set<String>) : WordList {
    override fun has(word: String) = words.contains(word)
}

/**
 * Repairs text before it goes to the voice so that every word is spoken. Findings on the phone: swear
 * words and slang are spoken fine, but a word missing from the voice's dictionary is skipped without a
 * sound. That hits capitalised contractions (What's), possessives (Wayne's) and unusual names
 * (Shreyansh, WhatsApp). Each such word is respelled to something the voice knows, and a word nothing
 * else works for is spelled out letter by letter, so nothing is left out. Digits, times and money are
 * turned into words first ([NumberWords]).
 */
object SpeechFixes {
    private val WORD = Regex("[A-Za-z]+(?:['\u2019][A-Za-z]+)*")

    /** Respellings that sound right, as plain known words. Keys are lower case. */
    val defaultPronunciations: Map<String, String> = mapOf(
        "whatsapp" to "what's app",
        "shreyansh" to "Shray ansh",
        "limgire" to "lim gear",
        "supabase" to "soo pa base",
        "vercel" to "ver sell",
        "kokoro" to "koh koh roh",
        "pennyworth" to "penny worth",
        "youtube" to "you tube",
        "instagram" to "insta gram",
        "gmail" to "g mail",
        "chatgpt" to "chat G P T",
        "openai" to "open A I",
        "api" to "A P I",
        "apk" to "A P K",
        "sms" to "S M S",
    )

    @Volatile private var words: WordList? = null
    @Volatile private var custom: Map<String, String> = emptyMap()

    /** Loads the voice's own dictionary (the first word on each line) so unknown words can be found. */
    fun loadWordList(lexicon: File) {
        if (!lexicon.isFile) return
        val set = HashSet<String>(131_072)
        lexicon.forEachLine { line ->
            val end = line.indexOfFirst { it == ' ' || it == '\t' }
            if (end > 0) set.add(line.substring(0, end))
        }
        if (set.isNotEmpty()) words = SetWordList(set)
    }

    /** The owner's own respellings, one "name = how it sounds" per line. Lines starting with # are ignored. */
    fun setCustom(text: String) {
        custom = parsePronunciations(text)
    }

    fun parsePronunciations(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            if (key.isNotEmpty() && value.isNotEmpty()) out[key] = value
        }
        return out
    }

    /** Fixes [text] using the loaded dictionary and respellings. */
    fun fix(text: String): String = fix(text, words, defaultPronunciations + custom)

    fun fix(text: String, list: WordList?, pronunciations: Map<String, String>): String =
        WORD.replace(NumberWords.speak(text)) { m -> fixWord(m.value.replace('\u2019', '\''), list, pronunciations) }

    private fun fixWord(word: String, list: WordList?, pron: Map<String, String>): String {
        val lower = word.lowercase()
        pron[lower]?.let { return it }
        val apostrophe = word.indexOf('\'')

        // Possessive of a respelled name: Shreyansh's -> Shray ansh
        if (lower.endsWith("'s")) {
            pron[lower.dropLast(2)]?.let { return it }
        }
        if (list == null) {
            // Without the dictionary the best that can be done is to lower-case contractions.
            return if (apostrophe > 0) lower else word
        }
        if (list.has(word)) return word
        if (list.has(lower)) return lower
        if (apostrophe > 0) return fixApostrophe(word, lower, list)
        if (word.length > 1 && list.has(word.replaceFirstChar { it.uppercase() })) {
            return word.replaceFirstChar { it.uppercase() }
        }
        return fixUnknown(word, lower, list)
    }

    private val IS_WORDS = setOf(
        "that", "it", "he", "she", "what", "who", "where", "how", "there", "here", "when", "why", "this",
    )

    private fun fixApostrophe(word: String, lower: String, list: WordList): String {
        val cut = word.indexOf('\'')
        val base = word.substring(0, cut)
        val tail = lower.substring(cut)
        val baseLower = base.lowercase()
        val said = if (base == "I") base else baseLower // "I" stays a capital letter
        if (lower == "can't") return "cannot"
        if (lower == "won't") return "will not"
        if (lower == "shan't") return "shall not"
        if (lower == "let's") return "let us"
        if (lower == "ain't") return "is not"
        val expansion = when {
            tail == "'s" && baseLower in IS_WORDS -> "$said is"
            tail == "n't" -> null
            tail == "'re" -> "$said are"
            tail == "'ve" -> "$said have"
            tail == "'ll" -> "$said will"
            tail == "'d" -> "$said would"
            tail == "'m" -> "$said am"
            else -> null
        }
        if (expansion != null) return expansion
        if (lower.endsWith("n't") && lower.length > 3) return lower.dropLast(3) + " not"

        // Possessive or anything else: say the name without the apostrophe so it is not lost.
        if (tail == "'s") {
            val plain = base + "s"
            if (list.has(plain) || list.has(plain.lowercase())) return plain
            if (list.has(base) || list.has(baseLower)) return base
            return fixUnknown(base, baseLower, list)
        }
        return fixUnknown(word.replace("'", ""), lower.replace("'", ""), list)
    }

    private fun fixUnknown(word: String, lower: String, list: WordList): String {
        if (list.has(lower)) return lower
        // An ending the dictionary does not have (organizing, moved, quickly): say the word it comes from.
        stems(lower).firstOrNull { it.length >= 3 && list.has(it) }?.let { return it }
        // Two known words stuck together (for example "moonlight" style names): say them apart.
        for (i in lower.length - 3 downTo 3) {
            val left = lower.substring(0, i)
            val right = lower.substring(i)
            if (list.has(left) && list.has(right)) return "$left $right"
        }
        // Last resort: spell it out, so it is heard rather than skipped.
        return word.uppercase().toList().joinToString(" ")
    }

    /** Possible base words of [w], most likely first. */
    private fun stems(w: String): List<String> {
        val out = ArrayList<String>()
        fun add(x: String) {
            if (x.length >= 3) out.add(x)
            if (x.length >= 4 && x[x.length - 1] == x[x.length - 2]) out.add(x.dropLast(1))
        }
        when {
            w.endsWith("ies") -> add(w.dropLast(3) + "y")
            w.endsWith("ing") -> {
                add(w.dropLast(3))
                add(w.dropLast(3) + "e")
            }
            w.endsWith("ied") -> add(w.dropLast(3) + "y")
            w.endsWith("ed") -> {
                add(w.dropLast(2))
                add(w.dropLast(1))
            }
            w.endsWith("es") -> {
                add(w.dropLast(2))
                add(w.dropLast(1))
            }
            w.endsWith("ly") -> add(w.dropLast(2))
            w.endsWith("est") -> {
                add(w.dropLast(3))
                add(w.dropLast(2))
            }
            w.endsWith("er") -> {
                add(w.dropLast(2))
                add(w.dropLast(1))
            }
            w.endsWith("s") -> add(w.dropLast(1))
        }
        return out
    }
}
