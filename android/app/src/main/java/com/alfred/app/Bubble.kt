package com.alfred.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/** A small round button over other apps: tap to talk to Alfred, drag to move, hold to remove. */
object Bubble {
    private var view: View? = null

    val shown: Boolean get() = view != null

    fun hide(context: Context) {
        view?.let { runCatching { context.getSystemService(WindowManager::class.java).removeView(it) } }
        view = null
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show(context: Context) {
        if (view != null) return
        val app = context.applicationContext
        val windows = app.getSystemService(WindowManager::class.java)
        val size = (56 * app.resources.displayMetrics.density).toInt()
        val bubble = TextView(app).apply {
            text = "A"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E6202A44"))
                setStroke(4, Color.parseColor("#FF6FD3FF"))
            }
        }
        val place = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            y = size * 4
        }
        val slop = ViewConfiguration.get(app).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var downAt = 0L
        var moved = false
        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = place.x
                    startY = place.y
                    downAt = event.eventTime
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) {
                        place.x = startX + dx.toInt()
                        place.y = startY + dy.toInt()
                        windows.updateViewLayout(bubble, place)
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    if (event.eventTime - downAt > 700) {
                        hide(app)
                    } else {
                        app.startActivity(
                            Intent(app, MainActivity::class.java).setAction(Intent.ACTION_ASSIST)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }
            true
        }
        runCatching { windows.addView(bubble, place) }.onSuccess { view = bubble }
    }
}

/** The "Alfred bubble" button in the pull-down quick settings. */
class BubbleTileService : TileService() {
    override fun onStartListening() = refresh()

    override fun onClick() {
        when {
            Bubble.shown -> Bubble.hide(applicationContext)
            Settings.canDrawOverlays(this) -> Bubble.show(this)
            else -> Toast.makeText(this, "Allow \"Show over other apps\" for Alfred first.", Toast.LENGTH_LONG).show()
        }
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        tile.state = if (Bubble.shown) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
