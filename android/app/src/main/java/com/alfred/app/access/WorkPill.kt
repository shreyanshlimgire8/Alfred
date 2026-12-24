package com.alfred.app.access

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Runs while Alfred works on the phone. Android cuts the network off from an app in the background unless it
 * has a foreground service like this one.
 */
class WorkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("work", "Working on your phone", NotificationManager.IMPORTANCE_LOW),
            )
            val note = NotificationCompat.Builder(this, "work")
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setContentTitle("Alfred is working")
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(43, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(43, note)
            }
        } catch (e: Exception) {
            Log.w("WorkService", "Could not start in the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        const val STOP = "com.alfred.app.work.STOP"
    }
}

/** A small capsule in the corner that stays for as long as Alfred is working, with a Stop button. */
object WorkPill {
    private var working = 0

    private class Pill(val windows: WindowManager, val view: View, val label: TextView) {
        fun say(text: String) {
            label.text = text
        }

        fun remove() {
            runCatching { windows.removeView(view) }
        }
    }

    /** Runs [block] with the pill showing. Tapping Stop ends it; [block] gets a way to say what it is doing. */
    suspend fun run(context: Context, label: String, block: suspend ((String) -> Unit) -> AgentResult): AgentResult =
        coroutineScope {
            val app = context.applicationContext
            val main = Handler(Looper.getMainLooper())
            var pill: Pill? = null
            val job = async(start = CoroutineStart.LAZY) { block { text -> main.post { pill?.say(text) } } }
            withContext(Dispatchers.Main) { pill = show(app, label) { job.cancel() } }
            begin(app)
            try {
                job.await()
            } catch (e: CancellationException) {
                if (!isActive) throw e
                AgentResult(false, "Stopped.", 0)
            } finally {
                withContext(NonCancellable + Dispatchers.Main) { pill?.remove() }
                end(app)
            }
        }

    @Synchronized
    private fun begin(app: Context) {
        working++
        runCatching { ContextCompat.startForegroundService(app, Intent(app, WorkService::class.java)) }
    }

    @Synchronized
    private fun end(app: Context) {
        working--
        if (working > 0) return
        // Sent as a command so it can never overtake the start above.
        runCatching { app.startService(Intent(app, WorkService::class.java).setAction(WorkService.STOP)) }
            .onFailure { app.stopService(Intent(app, WorkService::class.java)) }
    }

    private fun show(app: Context, text: String, onStop: () -> Unit): Pill? {
        val overApps = Settings.canDrawOverlays(app)
        val host: Context = if (overApps) app else AlfredAccessibilityService.instance ?: return null
        val density = host.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val dot = View(host).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF6E93FF.toInt(), 0xFFA77BFF.toInt()),
            ).apply { shape = GradientDrawable.OVAL }
        }
        ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.25f).apply {
            duration = 700
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
        val label = TextView(host).apply {
            this.text = text
            textSize = 13f
            setTextColor(0xFFF1F3FA.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(170)
            setPadding(dp(10), 0, dp(8), 0)
        }
        val stop = TextView(host).apply {
            this.text = "\u25A0"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xFFFF7A85.toInt())
            isClickable = true
            setOnClickListener { onStop() }
        }
        val capsule = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply {
                setColor(0xF511131B.toInt())
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), 0x806E93FF.toInt())
            }
            addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)))
            addView(label)
            addView(stop, LinearLayout.LayoutParams(dp(34), dp(34)))
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (overApps) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
            y = dp(4)
        }
        return runCatching {
            val windows = host.getSystemService(WindowManager::class.java)
            windows.addView(capsule, params)
            Pill(windows, capsule, label)
        }.getOrNull()
    }
}
