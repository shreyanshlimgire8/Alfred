package com.alfred.app.voice

// The idea of turning any wake phrase into the keyword model's pieces, with a bundled list of the model's
// pieces and their scores, is adapted from the Jarvis project (https://github.com/judejulius/jarvis,
// commit 746f3a4, voice/WakePhrase.kt). MIT licence, Copyright (c) 2026 Mohammad Joud Julius.
// See THIRD_PARTY_NOTICES.md in the repository root. assets/wake-pieces.txt is Jarvis's list for the same model.

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

object WakeModels {
    private const val RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download"

    /** Small keyword spotting model (about 5 MB kept after the 17 MB download). Any phrase works, no training. */
    val KWS = ModelSpec(
        id = "wake-kws-zipformer-3_3m",
        title = "Wake word (Hey Alfred)",
        purpose = "Listens for your wake phrase on the phone, using almost no battery. Nothing leaves the phone.",
        url = "$RELEASES/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2",
        sha256 = "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a",
        downloadBytes = 17_626_723L,
        archiveRoot = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01",
        fileName = null,
        version = "2024-01-01",
        include = { it.endsWith(".int8.onnx") || it == "tokens.txt" },
        // The files are named after the training run; the engine looks for the short names.
        rename = { it.replace("-epoch-12-avg-2-chunk-16-left-64", "") },
    )

    val FILES = arrayOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
}

/** Wake word preferences. */
class WakeSettings(context: Context) {
    private val prefs = context.getSharedPreferences("alfred_wake", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    var phrase: String
        get() = prefs.getString("phrase", null) ?: WakePhrase.DEFAULT
        set(value) = prefs.edit().putString("phrase", value).apply()
}

object WakePhrase {
    const val DEFAULT = "Hey Alfred"

    /** Other ways the model may hear a word, for phones and voices that say it a little differently. */
    private val VARIANTS = mapOf("ALFRED" to listOf("ELFRED", "ALFRID", "ALFORD", "ALPHRED"))

    fun clean(raw: String): String = raw.trim().replace(Regex("\\s+"), " ")

    /** One to four words made of letters only. Numbers and symbols can't be matched by the model. */
    fun isValid(phrase: String): Boolean = Regex("[A-Za-z]+( [A-Za-z]+){0,3}").matches(phrase) && phrase.length <= 40

    /** Reads lines of `piece score` into a map. */
    fun parseScores(lines: List<String>): Map<String, Float> {
        val scores = HashMap<String, Float>()
        for (line in lines) {
            val cut = line.lastIndexOf(' ')
            if (cut <= 0) continue
            val score = line.substring(cut + 1).toFloatOrNull() ?: continue
            scores[line.substring(0, cut)] = score
        }
        return scores
    }

    /** The phrase with one word swapped for each known alternative spelling. */
    fun variantPhrases(phrase: String): List<String> {
        val words = clean(phrase).uppercase().split(" ")
        val out = ArrayList<String>()
        words.forEachIndexed { i, word ->
            VARIANTS[word]?.forEach { alternative ->
                out.add(words.toMutableList().also { it[i] = alternative }.joinToString(" "))
            }
        }
        return out
    }

    /**
     * The keyword lines for [phrase], one per line of the result: the phrase itself, then the spelling
     * variants that can be written with the model's pieces. Null if the phrase itself can't be written.
     */
    fun keywordLine(phrase: String, scores: Map<String, Float>, boost: Float = 2.0f, threshold: Float = 0.1f): String? {
        val base = lineFor(phrase, scores, boost, threshold) ?: return null
        val extra = variantPhrases(phrase).mapNotNull { lineFor(it, scores, boost, threshold) }
        return (listOf(base) + extra).joinToString("\n")
    }

    /**
     * One keyword line: each word is cut into the model's pieces by the highest total score, for example
     * `▁HE Y ▁A L F RE D :2.0 #0.1 @WAKE`. Null if a word can't be written with the pieces.
     */
    private fun lineFor(phrase: String, scores: Map<String, Float>, boost: Float, threshold: Float): String? {
        val pieces = ArrayList<String>()
        for (word in clean(phrase).uppercase().split(" ")) {
            val input = "\u2581" + word
            val n = input.length
            val best = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
            val prev = IntArray(n + 1)
            best[0] = 0.0
            for (e in 1..n) {
                for (s in 0 until e) {
                    val score = scores[input.substring(s, e)] ?: continue
                    if (best[s] + score > best[e]) {
                        best[e] = best[s] + score
                        prev[e] = s
                    }
                }
            }
            if (best[n] == Double.NEGATIVE_INFINITY) return null
            val parts = ArrayList<String>()
            var e = n
            while (e > 0) {
                val s = prev[e]
                parts.add(input.substring(s, e))
                e = s
            }
            pieces.addAll(parts.reversed())
        }
        return pieces.joinToString(" ") + " :$boost #$threshold @WAKE"
    }

    fun loadScores(context: Context): Map<String, Float> =
        parseScores(context.assets.open("wake-pieces.txt").bufferedReader().use { it.readLines() })
}

/**
 * Keyword spotting over a 16 kHz microphone stream. Feed it chunks; it says when the phrase was heard.
 * Besides [keywordLine], it also uses any ways of saying the phrase learned from the user's own voice
 * (see [WakeLearned]).
 */
class WakeWordEngine(private val dir: File, keywordLine: String) {
    private fun path(name: String) = File(dir, name).absolutePath

    private val spotter: KeywordSpotter
    private val stream: OnlineStream

    init {
        val threshold = Regex("#([0-9.]+)").find(keywordLine)?.groupValues?.get(1) ?: "0.1"
        val learned = WakeLearned.readFrom(dir).map { "$it :2.0 #$threshold @WAKE" }
        val keywords = File(dir, "alfred_keywords.txt")
        keywords.writeText((listOf(keywordLine) + learned).joinToString("\n") + "\n")
        spotter = KeywordSpotter(
            config = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = path("encoder.int8.onnx"),
                        decoder = path("decoder.int8.onnx"),
                        joiner = path("joiner.int8.onnx"),
                    ),
                    tokens = path("tokens.txt"),
                    numThreads = 1,
                ),
                keywordsFile = keywords.absolutePath,
                keywordsScore = 2.0f,
                keywordsThreshold = 0.1f,
            ),
        )
        stream = spotter.createStream("")
    }

    /** True when the phrase was heard in the audio so far. */
    fun accept(samples: FloatArray): Boolean {
        stream.acceptWaveform(samples, SAMPLE_RATE)
        while (spotter.isReady(stream)) {
            spotter.decode(stream)
            if (spotter.getResult(stream).keyword.isNotBlank()) {
                spotter.reset(stream)
                return true
            }
        }
        return false
    }

    fun release() {
        stream.release()
        spotter.release()
    }
}
