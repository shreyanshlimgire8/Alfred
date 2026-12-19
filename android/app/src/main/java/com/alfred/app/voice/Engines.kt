package com.alfred.app.voice

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

const val SAMPLE_RATE = 16_000

// The component interfaces from the voice plan. Each can be swapped without touching the others.

interface VoiceActivityDetector {
    val isSpeech: Boolean
    fun accept(samples: FloatArray)
    fun reset()
    fun release()
}

interface OfflineSpeechRecognizer {
    fun newSession(): RecognitionSession
    fun release()
}

interface RecognitionSession {
    fun accept(samples: FloatArray)
    fun text(): String
    fun finish(): String
    fun close()
}

interface SpeechSynthesizer {
    val sampleRate: Int

    /** Calls [onAudio] with each finished chunk; return false from it to stop immediately. */
    fun synthesize(text: String, voice: Int, speed: Float, onAudio: (FloatArray) -> Boolean)
    fun release()
}

/** Silero voice activity detection through sherpa-onnx. */
class SileroVad(modelPath: String) : VoiceActivityDetector {
    private val vad = Vad(
        null,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = modelPath,
                threshold = 0.5f,
                minSilenceDuration = 0.5f,
                minSpeechDuration = 0.25f,
                windowSize = 512,
                maxSpeechDuration = 30f,
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
            provider = "cpu",
            debug = false,
        ),
    )

    override val isSpeech: Boolean get() = vad.isSpeechDetected()

    override fun accept(samples: FloatArray) {
        vad.acceptWaveform(samples)
        // Finished segments pile up inside the detector; only the live speech flag is used here.
        while (!vad.empty()) vad.pop()
    }

    override fun reset() = vad.reset()

    override fun release() = vad.release()
}

/** Streaming speech recognition (zipformer transducer) through sherpa-onnx. */
class SherpaRecognizer(private val dir: File) : OfflineSpeechRecognizer {
    private fun path(name: String) = File(dir, name).absolutePath

    private val recognizer = OnlineRecognizer(
        null,
        OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = path("encoder-epoch-99-avg-1.int8.onnx"),
                    decoder = path("decoder-epoch-99-avg-1.int8.onnx"),
                    joiner = path("joiner-epoch-99-avg-1.int8.onnx"),
                ),
                tokens = path("tokens.txt"),
                numThreads = 2,
                provider = "cpu",
                debug = false,
            ),
            enableEndpoint = true,
            decodingMethod = "greedy_search",
        ),
    )

    override fun newSession(): RecognitionSession = Session(recognizer, recognizer.createStream())

    override fun release() = recognizer.release()

    private class Session(private val r: OnlineRecognizer, private val stream: OnlineStream) : RecognitionSession {
        override fun accept(samples: FloatArray) {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            while (r.isReady(stream)) r.decode(stream)
        }

        override fun text(): String = r.getResult(stream).text

        override fun finish(): String {
            // A little trailing silence lets the model flush the last word.
            stream.acceptWaveform(FloatArray(SAMPLE_RATE / 2), SAMPLE_RATE)
            stream.inputFinished()
            while (r.isReady(stream)) r.decode(stream)
            return text().trim()
        }

        override fun close() = stream.release()
    }
}

/**
 * The audio callback handed to the native speech engine. It is a named class on purpose: the native code
 * finds `invoke` by its exact name and signature, and R8 rewrites that signature on lambdas, which made the
 * app abort inside the engine. A named class under com.alfred.app is covered by the keep rules.
 */
class TtsCallback(private val onAudio: (FloatArray) -> Boolean) : (FloatArray) -> Int {
    override fun invoke(samples: FloatArray): Int = if (onAudio(samples)) 1 else 0
}

/**
 * Kokoro speech synthesis through sherpa-onnx, one sentence at a time. [threads] matters a lot on phones
 * with a few fast and many slow cores: more threads can be slower, so it can be chosen in Voice Lab.
 */
class KokoroSynthesizer(private val dir: File, private val threads: Int = 2) : SpeechSynthesizer {
    private fun path(name: String) = File(dir, name).absolutePath

    private val tts = OfflineTts(
        null,
        OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = path("model.int8.onnx"),
                    voices = path("voices.bin"),
                    tokens = path("tokens.txt"),
                    dataDir = path("espeak-ng-data"),
                    // The British lexicon matches the British voices (bm_*, bf_*).
                    lexicon = path("lexicon-gb-en.txt"),
                    lang = "en-gb",
                    dictDir = path("dict"),
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
            maxNumSentences = 1,
        ),
    )

    override val sampleRate: Int get() = tts.sampleRate()

    override fun synthesize(text: String, voice: Int, speed: Float, onAudio: (FloatArray) -> Boolean) {
        tts.generateWithCallback(text, voice, speed, TtsCallback(onAudio))
    }

    override fun release() = tts.release()
}

/**
 * Reads 16 kHz mono microphone audio in small chunks until the callback returns false. With [autoGain] (the
 * default) quiet voices are lifted to the level the models expect, see [MicGain].
 */
class MicCapture {
    @SuppressLint("MissingPermission")
    suspend fun capture(
        chunkSamples: Int = 512,
        autoGain: Boolean = true,
        onChunk: (FloatArray) -> Boolean,
    ) = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        )
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
            maxOf(minBuffer, SAMPLE_RATE * 4),
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("The microphone could not be opened. Is another app using it?")
        }
        val gain = if (autoGain) MicGain() else null
        val seconds = chunkSamples.toFloat() / SAMPLE_RATE
        try {
            record.startRecording()
            val buffer = FloatArray(chunkSamples)
            while (isActive) {
                var filled = 0
                while (filled < chunkSamples) {
                    val n = record.read(buffer, filled, chunkSamples - filled, AudioRecord.READ_BLOCKING)
                    if (n < 0) throw IllegalStateException("Microphone read failed ($n).")
                    filled += n
                }
                gain?.process(buffer, seconds)
                if (!onChunk(buffer.copyOf())) break
            }
        } finally {
            try {
                record.stop()
            } catch (_: IllegalStateException) {
                // already stopped
            }
            record.release()
        }
    }
}

/** Plays float PCM as it arrives. [stopNow] cuts playback immediately and drops anything queued. */
class PcmPlayer(private val sampleRate: Int) {
    private val track: AudioTrack

    init {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        )
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBuffer, sampleRate * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    fun write(samples: FloatArray) {
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
        track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
    }

    /** Waits until everything written so far has been heard. */
    fun finish(totalFrames: Long) {
        track.stop() // in stream mode this plays out the queued audio first
        var waited = 0
        while (track.playbackHeadPosition < totalFrames && waited < 10_000) {
            Thread.sleep(20)
            waited += 20
        }
    }

    fun stopNow() {
        try {
            track.pause()
            track.flush()
        } catch (_: IllegalStateException) {
            // already released
        }
    }

    fun release() = track.release()
}
