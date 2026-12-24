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
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The sheet at the bottom of the screen, drawn over other apps during a hands-free conversation: the words as
 * they are heard or spoken, above a band of light that follows the voice. Tapping anywhere outside it, or the
 * cross, sends Alfred away ([dismissed]); tapping the light cuts him off while he is talking. It needs the
 * "Display over other apps" permission, which also lets Alfred open apps from the background.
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

    /** Set when the light is tapped to cut Alfred off. */
    @Volatile var interruptRequested = false

    /** True once the owner has sent Alfred away; the conversation ends when it sees this. */
    @Volatile var dismissed = false
        private set

    fun resetDismissed() {
        dismissed = false
    }

    private fun dp(value: Int) = (value * density).toInt()

    fun canShow(): Boolean = Settings.canDrawOverlays(context)

    /** Shows the sheet (or updates its heading if already showing). */
    fun show(heading: String) {
        main.post {
            if (!canShow()) return@post
            try {
                if (root == null) build()
                apply(heading)
            } catch (e: Exception) {
                Log.w("AlfredIsland", "Could not show the sheet", e)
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
            if (title?.text.toString() == "ALFRED" && text.isNotEmpty()) orb?.mode = OrbView.Mode.SPEAKING
        }
    }

    /** Removes the sheet after [delayMs], so the last words can be read. */
    fun hide(delayMs: Long = 0L) {
        main.postDelayed({
            root?.let { view -> runCatching { windows.removeView(view) } }
            root = null
            title = null
            body = null
            orb = null
        }, delayMs)
    }

    private fun apply(heading: String) {
        title?.text = heading
        body?.hint = if (heading == "LISTENING") "Listening\u2026" else ""
        orb?.mode = when (heading) {
            "LISTENING" -> OrbView.Mode.LISTENING
            "YOU", "ALFRED" -> OrbView.Mode.THINKING
            else -> OrbView.Mode.IDLE
        }
    }

    private fun build() {
        val heading = TextView(context).apply {
            setTextColor(0xFFC8A45C.toInt())
            textSize = 11f
            letterSpacing = 0.25f
        }
        val close = TextView(context).apply {
            text = "\u2715"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(0x99FFFFFF.toInt())
            isClickable = true
            setOnClickListener {
                dismissed = true
                hide(0)
            }
        }
        val top = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(heading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(close, LinearLayout.LayoutParams(dp(36), dp(36)))
        }
        val text = TextView(context).apply {
            setTextColor(0xFFF4F1EA.toInt())
            setHintTextColor(0x99F4F1EA.toInt())
            textSize = 22f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setLineSpacing(dp(3).toFloat(), 1f)
            maxLines = 7
            ellipsize = TextUtils.TruncateAt.END
        }
        val light = OrbView(context).apply {
            isClickable = true
            setOnClickListener { interruptRequested = true }
        }
        val side = dp(26)
        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xF5080A10.toInt(), 0xFA111730.toInt()),
            ).apply {
                val r = dp(34).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            clipToOutline = true
            elevation = dp(16).toFloat()
            addView(top.apply { setPadding(side, dp(14), dp(16), 0) })
            addView(text.apply { setPadding(side, dp(6), side, dp(8)) })
            addView(light, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(104)))
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    dismissed = true
                    hide(0)
                }
                false
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM }
        windows.addView(sheet, params)
        root = sheet
        title = heading
        body = text
        orb = light
    }
}
