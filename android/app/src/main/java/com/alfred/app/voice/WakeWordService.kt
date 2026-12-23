package com.alfred.app.voice

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
 * What the microphone hears is brought to the level the models expect before the wake word model sees it
 * ([MicGain]); quiet speech is otherwise missed. The last two seconds are kept, so on a wake the words said
 * just before and after the phrase are not lost.
 *
 * Battery: the keyword model is tiny and runs on one thread. Audio is read in 0.1 second blocks so the phrase
 * is noticed as soon as it is said. Listening stops by itself while battery saver is on
 * or the battery is under 15% and not charging. [WakeStatus] shows the measured processor use.
 *
 * On hearing the phrase it either talks with the user without opening Alfred
 * ([HandsFree], when it is switched on and ready) or posts a "Tap to talk" notification and tries to open
 * Alfred.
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
        private const val LOW_BATTERY_PERCENT = 15
        private const val PREROLL_BLOCKS = 20 // 2 seconds of 0.1 second blocks
        private const val TALKING_RMS = 0.025f // half the level speech is brought to by MicGain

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
    private lateinit var tuning: WakeTuning
    private lateinit var notes: NotificationManager
    private val handsFree by lazy { HandsFree(applicationContext) }

    @Volatile private var alive = false
    @Volatile private var paused = false
    @Volatile private var cooldownUntil = 0L
    private var worker: Thread? = null
    @Volatile private var shownStatus = ""

    /** The audio heard just before the wake phrase was confirmed (at the right volume). */
    @Volatile private var lastPreroll: List<FloatArray> = emptyList()

    /** True if you carried on speaking straight after the wake phrase. */
    @Volatile private var stillTalking = false

    private var guardCheckedAt = 0L
    private var guardReason: String? = null
    private var cpuLastAt = 0L
    private var cpuLastThread = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = WakeSettings(this)
        tuning = WakeTuning(this)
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
            WakeStatus.problem = "Android would not start the background listener: ${e.message ?: e.javaClass.simpleName}"
            stopSelf()
            return START_NOT_STICKY
        }
        WakeStatus.running = true
        WakeStatus.state = current
        WakeStatus.problem = null
        if (worker == null) {
            alive = true
            worker = Thread({ loop() }, "alfred-wake").also { it.start() }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping Alfred away from recent apps must not stop the wake word; the notification stays.
        Log.i(TAG, "Alfred was swiped away; the wake word keeps listening")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        alive = false
        worker?.interrupt()
        WakeStatus.running = false
        WakeStatus.state = "Off"
        super.onDestroy()
    }

    // ---- when to listen ----

    /** Why listening should pause to save battery, or null. Checked at most every 5 seconds. */
    private fun savingReason(): String? {
        val now = SystemClock.elapsedRealtime()
        if (now - guardCheckedAt < 5_000) return guardReason
        guardCheckedAt = now
        guardReason = when {
            getSystemService(PowerManager::class.java).isPowerSaveMode -> "battery saver is on"
            batteryLow() -> "the battery is under $LOW_BATTERY_PERCENT%"
            else -> null
        }
        return guardReason
    }

    private fun batteryLow(): Boolean {
        val info = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val level = info.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = info.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val plugged = info.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return !plugged && level >= 0 && scale > 0 && level * 100 / scale < LOW_BATTERY_PERCENT
    }

    private fun shouldListen(): Boolean = !paused && !appVisible && savingReason() == null

    private fun status(): String = when {
        paused -> "Paused"
        appVisible -> "Waiting while Alfred is open"
        savingReason() != null -> "Paused to save battery (${savingReason()})"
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
        WakeStatus.state = current
        if (current == shownStatus) return
        shownStatus = current
        runCatching { notes.notify(ID_LISTEN, listenNotification(current)) }
    }

    private fun loop() {
        var engine: WakeWordEngine? = null
        try {
            WakeStatus.state = "Loading the wake word model"
            val models = ModelManager(applicationContext)
            if (!models.isInstalled(WakeModels.KWS)) {
                fail("The wake word model is not downloaded. Open Voice Lab to download it.")
                return
            }
            val line = WakePhrase.keywordLine(
                settings.phrase, WakePhrase.loadScores(this), threshold = tuning.threshold,
            )
            if (line == null) {
                fail("The wake phrase can't be recognised. Choose a phrase of one to four plain words.")
                return
            }
            CrashReporter.breadcrumb(this, "Wake word: loading the keyword model")
            val loaded = WakeWordEngine(models.dir(WakeModels.KWS), line)
            engine = loaded
            CrashReporter.clearBreadcrumb(this)
            if (HandsFree.ready(this)) {
                runCatching { handsFree.warmUp() }.onFailure { Log.w(TAG, "Could not get ready early", it) }
            }

            while (alive) {
                refreshStatus()
                if (!shouldListen() || SystemClock.elapsedRealtime() < cooldownUntil) {
                    Thread.sleep(500)
                    continue
                }
                if (listenOnce(loaded)) {
                    onWake()
                } else if (alive && shouldListen()) {
                    Thread.sleep(1000) // the microphone was not available; try again shortly
                }
            }
        } catch (e: InterruptedException) {
            // service is stopping
        } catch (e: Throwable) {
            Log.e(TAG, "Wake word stopped", e)
            fail("The wake word stopped: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { engine?.release() }
            runCatching { handsFree.release() }
            CrashReporter.clearBreadcrumb(this)
        }
    }

    private fun fail(text: String) {
        WakeStatus.problem = text
        postProblem(text)
        stopSelf()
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
                maxOf(minBuffer, SAMPLE_RATE * 4),
            )
        } catch (e: SecurityException) {
            WakeStatus.problem = "The microphone permission is missing."
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            WakeStatus.problem = "The microphone could not be opened (another app may be using it)."
            return false
        }
        try {
            record.startRecording()
            WakeStatus.problem = null
            cpuLastAt = 0L
            val blockSeconds = 0.1f
            val buffer = FloatArray((SAMPLE_RATE * blockSeconds).toInt())
            val gain = MicGain()
            val recent = ArrayDeque<FloatArray>()
            fun readBlock(): Boolean {
                var filled = 0
                while (filled < buffer.size && alive) {
                    val n = record.read(buffer, filled, buffer.size - filled, AudioRecord.READ_BLOCKING)
                    if (n < 0) return false
                    filled += n
                }
                gain.process(buffer, blockSeconds)
                recent.addLast(buffer.copyOf())
                if (recent.size > PREROLL_BLOCKS) recent.removeFirst()
                return true
            }
            while (alive && shouldListen()) {
                if (!readBlock()) return false
                if (engine.accept(buffer)) {
                    // A moment more shows whether you paused or went straight on with the request.
                    var loud = 0
                    repeat(3) { i ->
                        if (readBlock() && i > 0 && MicGain.rms(buffer) > TALKING_RMS) loud++
                    }
                    stillTalking = loud == 2
                    lastPreroll = recent.toList()
                    return true
                }
                trackCpu()
                refreshStatus()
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

    /** Measures the share of one core this listening thread uses, over 10 second windows. */
    private fun trackCpu() {
        val now = SystemClock.elapsedRealtime()
        val thread = SystemClock.currentThreadTimeMillis()
        if (cpuLastAt == 0L) {
            cpuLastAt = now
            cpuLastThread = thread
            return
        }
        if (now - cpuLastAt < 10_000) return
        WakeStatus.cpuPercent = 100f * (thread - cpuLastThread) / (now - cpuLastAt)
        cpuLastAt = now
        cpuLastThread = thread
    }

    private fun onWake() {
        WakeStatus.heardCount += 1
        WakeStatus.lastHeardAt = System.currentTimeMillis()
        cooldownUntil = SystemClock.elapsedRealtime() + 4_000
        // Talk without opening Alfred when that is switched on and everything it needs is there.
        if (HandsFree.isEnabled(this)) {
            val missing = HandsFree.missing(this)
            if (missing == null) {
                try {
                    handsFree.converse({ alive && !appVisible && !paused }, lastPreroll, stillTalking)
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w(TAG, "Hands-free conversation failed", e)
                    WakeStatus.problem = "Hands-free stopped: ${e.message ?: e.javaClass.simpleName}"
                    postProblem("Hands-free stopped: ${e.message ?: e.javaClass.simpleName}")
                }
                cooldownUntil = SystemClock.elapsedRealtime() + 2_000
                return
            }
            WakeStatus.problem = "Hands-free is on but not ready: $missing. Showing Tap to talk instead."
        }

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
