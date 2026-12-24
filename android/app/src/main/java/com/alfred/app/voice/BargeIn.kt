package com.alfred.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Log

/**
 * Listens for the wake phrase while Alfred is talking, so you can cut in by saying it. The phone's echo
 * canceller is used to take Alfred's own voice out of what the microphone hears.
 */
class BargeIn(private val context: Context) {
    @Volatile var heard = false
        private set

    @Volatile private var running = false
    private var thread: Thread? = null
    private var engine: WakeWordEngine? = null

    fun start() {
        if (thread != null) return
        heard = false
        running = true
        thread = Thread({ listen() }, "alfred-barge").also { it.start() }
    }

    fun stop() {
        running = false
        runCatching { thread?.join(1_500) }
        thread = null
        heard = false
    }

    fun release() {
        stop()
        runCatching { engine?.release() }
        engine = null
    }

    private fun load(): WakeWordEngine? {
        engine?.let { return it }
        val models = ModelManager(context)
        if (!models.isInstalled(WakeModels.KWS)) return null
        val line = WakePhrase.keywordLine(
            WakeSettings(context).phrase, WakePhrase.loadScores(context), threshold = WakeTuning(context).threshold,
        ) ?: return null
        return WakeWordEngine(models.dir(WakeModels.KWS), line).also { engine = it }
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        var record: AudioRecord? = null
        var echo: AcousticEchoCanceler? = null
        try {
            val spotter = load() ?: return
            val min = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT,
            )
            val r = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
                maxOf(min, SAMPLE_RATE * 4),
            )
            record = r
            if (r.state != AudioRecord.STATE_INITIALIZED) return
            if (AcousticEchoCanceler.isAvailable()) {
                echo = AcousticEchoCanceler.create(r.audioSessionId)?.also { it.setEnabled(true) }
            }
            val buffer = FloatArray(SAMPLE_RATE / 10)
            val gain = MicGain()
            r.startRecording()
            while (running) {
                var filled = 0
                while (filled < buffer.size && running) {
                    val n = r.read(buffer, filled, buffer.size - filled, AudioRecord.READ_BLOCKING)
                    if (n < 0) return
                    filled += n
                }
                gain.process(buffer, 0.1f)
                if (spotter.accept(buffer)) {
                    heard = true
                    return
                }
            }
        } catch (e: Throwable) {
            Log.w("BargeIn", "Could not listen while speaking", e)
        } finally {
            runCatching { record?.stop() }
            record?.release()
            echo?.release()
        }
    }
}
