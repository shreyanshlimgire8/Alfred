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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A small panel at the top of the screen, drawn over other apps, that shows what Alfred is doing while the
 * hands-free conversation runs: the microphone level and the words as they are heard, then the reply as it is
 * written. It needs the "Display over other apps" permission, which also lets Alfred start alarms, timers and
 * calls from the background while the panel is showing (Android allows that for an app with a visible window).
 * Tapping the panel sends Alfred away ([dismissed]).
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
    private var levelBar: View? = null
    private var trackWidth = 0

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
                title?.text = heading
            } catch (e: Exception) {
                Log.w(TAG, "Could not show the panel", e)
                root = null
            }
        }
    }

    fun heading(text: String) {
        main.post { title?.text = text }
    }

    fun body(text: String) {
        main.post { body?.text = text }
    }

    fun level(value: Float) {
        main.post {
            val bar = levelBar ?: return@post
            val width = (trackWidth * value.coerceIn(0f, 1f)).toInt().coerceAtLeast(dp(4))
            if (bar.layoutParams.width != width) {
                bar.layoutParams = bar.layoutParams.apply { this.width = width }
            }
        }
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
            levelBar = null
        }, delayMs)
    }

    private fun build() {
        val metrics = context.resources.displayMetrics
        val margin = dp(12)
        val padding = dp(16)
        trackWidth = metrics.widthPixels - 2 * margin - 2 * padding

        val heading = TextView(context).apply {
            setTextColor(GOLD)
            textSize = 11f
            letterSpacing = 0.2f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val text = TextView(context).apply {
            setTextColor(IVORY)
            textSize = 17f
            maxLines = 5
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(6), 0, dp(10))
        }
        val bar = View(context).apply {
            background = GradientDrawable().apply {
                setColor(GOLD)
                cornerRadius = dp(2).toFloat()
            }
        }
        val track = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(0x33C8A45C)
                cornerRadius = dp(2).toFloat()
            }
            addView(bar, FrameLayout.LayoutParams(dp(4), dp(3)))
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, dp(12), padding, dp(14))
            background = GradientDrawable().apply {
                setColor(0xF2121418.toInt())
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), 0x66C8A45C)
            }
            elevation = dp(8).toFloat()
            isClickable = true
            setOnClickListener {
                dismissed = true
                hide(0)
            }
            addView(heading)
            addView(text, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(track, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        }

        val params = WindowManager.LayoutParams(
            metrics.widthPixels - 2 * margin,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(40)
        }
        windows.addView(card, params)
        root = card
        title = heading
        body = text
        levelBar = bar
    }

    private companion object {
        const val TAG = "AlfredIsland"
        const val GOLD = 0xFFC8A45C.toInt()
        const val IVORY = 0xFFEDE6D6.toInt()
    }
}
