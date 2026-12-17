package com.alfred.app.voice

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.alfred.app.CrashReporter
import com.alfred.app.MainActivity

/**
 * Listens for the wake phrase in the background. It holds the microphone only while Alfred is closed and
 * not paused; while Alfred is open the Mic button is used instead. A foreground service with a visible
 * notification (Pause and Stop buttons), as Android requires for background microphone use.
 *
 * On hearing the phrase it plays a short beep, posts a "Tap to talk" notification and tries to open Alfred.
 * Android 10 and newer usually refuse to let a background service open a window, so the notification is the
 * dependable route.
 */
class WakeWordService : Service() {
    companion object {
        const val ACTION_STOP = "com.alfred.app.wake.STOP"
        const val ACTION_PAUSE = "com.alfred.app.wake.PAUSE"
        const val ACTION_RESUME = "com.alfred.app.wake.RESUME"

        private const val CHANNEL_LISTEN = "wake_listen"
        private const val CHANNEL_HEARD = "wake_heard"
        private const val ID_LISTEN = 41
        private const val ID_HEARD = 42
        private const val TAG = "WakeWordService"

        /** Set by the main screen: true while Alfred is visible. */
        @Volatile var appVisible = false

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }

        fun clearHeardNotification(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(ID_HEARD)
        }
    }

    private lateinit var settings: WakeSettings
    private lateinit var notes: NotificationManager

    @Volatile private var alive = false
    @Volatile private var paused = false
    @Volatile private var cooldownUntil = 0L
    private var worker: Thread? = null
    @Volatile private var shownStatus = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = WakeSettings(this)
        notes = getSystemService(NotificationManager::class.java)
        notes.createNotificationChannel(
            NotificationChannel(CHANNEL_LISTEN, "Listening for the wake word", NotificationManager.IMPORTANCE_LOW),
        )
        notes.createNotificationChannel(
            NotificationChannel(CHANNEL_HEARD, "Wake word heard", NotificationManager.IMPORTANCE_HIGH),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                settings.enabled = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> paused = true
            ACTION_RESUME -> paused = false
        }
        val current = status()
        try {
            val notification = listenNotification(current)
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID_LISTEN, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(ID_LISTEN, notification)
            }
            shownStatus = current
        } catch (e: Exception) {
            Log.w(TAG, "Could not start in the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker == null) {
            alive = true
            worker = Thread({ loop() }, "alfred-wake").also { it.start() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        alive = false
        worker?.interrupt()
        super.onDestroy()
    }

    private fun status(): String = when {
        paused -> "Paused"
        appVisible -> "Waiting while Alfred is open"
        else -> "Listening for \"${settings.phrase}\""
    }

    private fun listenNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(code: Int, action: String) = PendingIntent.getService(
            this, code, Intent(this, WakeWordService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_LISTEN)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Alfred")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, if (paused) "Resume" else "Pause", action(1, if (paused) ACTION_RESUME else ACTION_PAUSE))
            .addAction(0, "Stop", action(2, ACTION_STOP))
            .build()
    }

    private fun refreshStatus() {
        val current = status()
        if (current == shownStatus) return
        shownStatus = current
        runCatching { notes.notify(ID_LISTEN, listenNotification(current)) }
    }

    private fun loop() {
        var engine: WakeWordEngine? = null
        try {
            val models = ModelManager(applicationContext)
            if (!models.isInstalled(WakeModels.KWS)) {
                postProblem("The wake word model is not downloaded. Open Voice Lab to download it.")
                stopSelf()
                return
            }
            val line = WakePhrase.keywordLine(settings.phrase, WakePhrase.loadScores(this))
            if (line == null) {
                postProblem("The wake phrase can't be recognised. Choose a phrase of one to four plain words.")
                stopSelf()
                return
            }
            CrashReporter.breadcrumb(this, "Wake word: loading the keyword model")
            val loaded = WakeWordEngine(models.dir(WakeModels.KWS), line)
            engine = loaded
            CrashReporter.clearBreadcrumb(this)

            while (alive) {
                refreshStatus()
                if (paused || appVisible || SystemClock.elapsedRealtime() < cooldownUntil) {
                    Thread.sleep(250)
                    continue
                }
                if (listenOnce(loaded)) {
                    onWake()
                } else if (alive && !paused && !appVisible) {
                    Thread.sleep(1000) // the microphone was not available; try again shortly
                }
            }
        } catch (e: InterruptedException) {
            // service is stopping
        } catch (e: Throwable) {
            Log.e(TAG, "Wake word stopped", e)
            postProblem("The wake word stopped: ${e.message ?: e.javaClass.simpleName}")
            stopSelf()
        } finally {
            runCatching { engine?.release() }
            CrashReporter.clearBreadcrumb(this)
        }
    }

    /** Listens until the phrase is heard (true) or Alfred should let go of the microphone (false). */
    @SuppressLint("MissingPermission")
    private fun listenOnce(engine: WakeWordEngine): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        )
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
                maxOf(minBuffer, SAMPLE_RATE * 2),
            )
        } catch (e: SecurityException) {
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        try {
            record.startRecording()
            val buffer = FloatArray(SAMPLE_RATE / 10)
            while (alive && !paused && !appVisible) {
                var filled = 0
                while (filled < buffer.size && alive) {
                    val n = record.read(buffer, filled, buffer.size - filled, AudioRecord.READ_BLOCKING)
                    if (n < 0) return false
                    filled += n
                }
                if (engine.accept(buffer)) return true
            }
        } finally {
            try {
                record.stop()
            } catch (_: IllegalStateException) {
                // already stopped
            }
            record.release()
        }
        return false
    }

    private fun onWake() {
        cooldownUntil = SystemClock.elapsedRealtime() + 4_000
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80).startTone(ToneGenerator.TONE_PROP_ACK, 200) }
        val open = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_WAKE, true)
        }
        val tap = PendingIntent.getActivity(
            this, 3, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val heard = NotificationCompat.Builder(this, CHANNEL_HEARD)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Alfred is listening")
            .setContentText("Tap to talk")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setTimeoutAfter(15_000)
            .setContentIntent(tap)
            .build()
        runCatching { notes.notify(ID_HEARD, heard) }
        // Works while the screen is on and Alfred was recently used; otherwise Android refuses silently.
        runCatching { startActivity(open) }
    }

    private fun postProblem(text: String) {
        val n = NotificationCompat.Builder(this, CHANNEL_HEARD)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Alfred wake word")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        runCatching { notes.notify(ID_HEARD, n) }
    }
}
