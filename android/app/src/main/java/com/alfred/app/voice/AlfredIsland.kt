package com.alfred.app.voice

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The panel at the bottom of the screen, drawn over other apps, that shows what Alfred is doing while the
 * hands-free conversation runs: a glowing orb that follows your voice, the words as they are heard, then the
 * reply as it is written. It needs the "Display over other apps" permission, which also lets Alfred start alarms, timers and
 * calls from the background while the panel is showing (Android allows that for an app with a visible window).
 * The cross sends Alfred away ([dismissed]).
 *
 * All methods may be called from any thread.
 */
class AlfredIsland(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val windows = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density

    private var root: View? = null
    private var title: TextView? = null
    private var body: TextView? = null
    private var orb: OrbView? = null

    /** Set when the orb or the stop button is tapped to cut Alfred off. */
    @Volatile var interruptRequested = false

    /** True once the owner has tapped the panel to send Alfred away; the conversation ends when it sees this. */
    @Volatile var dismissed = false
        private set

    fun resetDismissed() {
        dismissed = false
    }

    private fun dp(value: Int) = (value * density).toInt()

    fun canShow(): Boolean = Settings.canDrawOverlays(context)

    /** Shows the panel (or updates its heading if already showing). */
    fun show(heading: String) {
        main.post {
            if (!canShow()) return@post
            try {
                if (root == null) build()
                apply(heading)
            } catch (e: Exception) {
                Log.w(TAG, "Could not show the panel", e)
                root = null
            }
        }
    }

    fun heading(text: String) {
        main.post { apply(text) }
    }

    fun body(text: String) {
        main.post {
            body?.text = text
            body?.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            if (title?.text.toString() == "ALFRED" && text.isNotEmpty()) orb?.mode = OrbView.Mode.SPEAKING
        }
    }

    fun level(value: Float) {
        VoiceLevel.value = value.coerceIn(0f, 1f)
    }

    /** Removes the panel after [delayMs], so the last words can be read. */
    fun hide(delayMs: Long = 0L) {
        main.postDelayed({
            root?.let { view ->
                runCatching { windows.removeView(view) }
            }
            root = null
            title = null
            body = null
            orb = null
        }, delayMs)
    }

    private fun modeFor(heading: String) = when (heading) {
        "LISTENING" -> OrbView.Mode.LISTENING
        "YOU", "ALFRED" -> OrbView.Mode.THINKING
        else -> OrbView.Mode.IDLE
    }

    private fun apply(heading: String) {
        title?.text = heading
        orb?.mode = modeFor(heading)
    }

    private fun circle(symbol: String, onTap: () -> Unit) = TextView(context).apply {
        text = symbol
        textSize = 20f
        gravity = Gravity.CENTER
        setTextColor(IVORY)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xF0171A26.toInt())
            setStroke(dp(1), 0x445B8CFF)
        }
        isClickable = true
        setOnClickListener { onTap() }
    }

    private fun build() {
        val metrics = context.resources.displayMetrics
        val margin = dp(12)

        val heading = TextView(context).apply {
            setTextColor(GOLD)
            textSize = 11f
            letterSpacing = 0.2f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val text = TextView(context).apply {
            setTextColor(IVORY)
            textSize = 19f
            maxLines = 6
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xF2101118.toInt(), 0xF2151B30.toInt()),
            ).apply {
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), 0x445B8CFF)
            }
            addView(heading)
            addView(text)
        }
        val ball = OrbView(context).apply {
            isClickable = true
            // Tapping the orb cuts in while Alfred is talking.
            setOnClickListener { interruptRequested = true }
        }
        val spacer = View(context)
        val close = circle("\u2715") {
            dismissed = true
            hide(0)
        }
        val stop = circle("\u25A0") { interruptRequested = true }
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(close, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
            addView(ball, LinearLayout.LayoutParams(dp(120), dp(120)))
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(stop, LinearLayout.LayoutParams(dp(52), dp(52)))
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val params = WindowManager.LayoutParams(
            metrics.widthPixels - 2 * margin,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(24)
        }
        windows.addView(column, params)
        root = column
        title = heading
        body = text
        orb = ball
    }

    private companion object {
        const val TAG = "AlfredIsland"
        const val GOLD = 0xFFC8A45C.toInt()
        const val IVORY = 0xFFEDE6D6.toInt()
    }
}
