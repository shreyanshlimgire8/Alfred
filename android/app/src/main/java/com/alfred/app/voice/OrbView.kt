package com.alfred.app.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** How loud the voice Alfred is hearing is right now, from 0 to 1. Written by whoever has the microphone. */
object VoiceLevel {
    @Volatile var value = 0f
}

/** A glowing orb that moves with your voice while listening, swirls while thinking and pulses while speaking. */
class OrbView(context: Context) : View(context) {
    enum class Mode { LISTENING, THINKING, SPEAKING, IDLE }

    var mode = Mode.IDLE

    private var smooth = 0f
    private val path = Path()
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blobs = Array(3) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) / 2f
        if (r <= 0f) return
        glow.shader = RadialGradient(cx, cy, r, 0x995B8CFF.toInt(), 0x005B8CFF, Shader.TileMode.CLAMP)
        val colors = intArrayOf(0xCC3D7BFF.toInt(), 0xAA9B5CFF.toInt(), 0x99E0B45C.toInt())
        blobs.forEachIndexed { i, paint ->
            val dx = (i - 1) * r * 0.25f
            paint.shader = RadialGradient(
                cx + dx, cy - r * 0.15f, r * 0.8f, colors[i], colors[i] and 0x44FFFFFF, Shader.TileMode.CLAMP,
            )
        }
        core.shader = RadialGradient(cx, cy, r * 0.35f, 0xEEFFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        val target = when (mode) {
            Mode.LISTENING -> VoiceLevel.value
            Mode.SPEAKING -> 0.35f + 0.3f * sin(t * 9f) * sin(t * 3.7f)
            Mode.THINKING -> 0.15f
            Mode.IDLE -> 0.05f
        }
        smooth += (target - smooth) * if (target > smooth) 0.45f else 0.12f
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f
        val speed = if (mode == Mode.THINKING) 3.2f else 1.4f

        canvas.save()
        canvas.scale(0.72f + 0.28f * smooth, 0.72f + 0.28f * smooth, cx, cy)
        canvas.drawCircle(cx, cy, r, glow)
        canvas.restore()

        blobs.forEachIndexed { i, paint ->
            path.rewind()
            val base = r * (0.46f + 0.18f * smooth)
            val wobble = 0.04f + 0.2f * smooth
            val turn = t * speed * (if (i == 1) -1f else 1f) + i * 2.1f
            for (step in 0..48) {
                val a = (step / 48f * 2 * PI).toFloat()
                val k = 1f + wobble * (0.6f * sin(3 * a + turn) + 0.4f * sin(2 * a - turn * 1.3f))
                val x = cx + cos(a) * base * k
                val y = cy + sin(a) * base * k
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            canvas.drawPath(path, paint)
        }
        canvas.drawCircle(cx, cy, r * (0.22f + 0.1f * smooth), core)
        postInvalidateOnAnimation()
    }
}
