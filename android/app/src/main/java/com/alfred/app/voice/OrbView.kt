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
import kotlin.math.sin

/** How loud the voice Alfred is hearing is right now, from 0 to 1. Written by whoever has the microphone. */
object VoiceLevel {
    @Volatile var value = 0f
}

/** A soft band of coloured light that rises with your voice, drifts while thinking and pulses while speaking. */
class OrbView(context: Context) : View(context) {
    enum class Mode { LISTENING, THINKING, SPEAKING, IDLE }

    var mode = Mode.IDLE

    private var smooth = 0f
    private val wave = Path()
    private val lights = intArrayOf(0xFF2F6BFF.toInt(), 0xFF8E54FF.toInt(), 0xFF22C7E8.toInt(), 0xFFD9A94E.toInt()).map { color ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(0f, 0f, 1f, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
            alpha = 190
        }
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xCCFFFFFF.toInt()
    }

    override fun onDraw(canvas: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        val target = when (mode) {
            Mode.LISTENING -> VoiceLevel.value
            Mode.SPEAKING -> 0.45f + 0.35f * sin(t * 8f) * sin(t * 3.1f)
            Mode.THINKING -> 0.2f
            Mode.IDLE -> 0.05f
        }
        smooth += (target - smooth) * if (target > smooth) 0.4f else 0.1f
        val w = width.toFloat()
        val h = height.toFloat()
        val speed = if (mode == Mode.THINKING) 2.6f else 1.1f

        lights.forEachIndexed { i, paint ->
            val phase = t * speed + i * 1.7f
            val x = w * (0.14f + 0.24f * i) + sin(phase) * w * 0.12f
            val tall = h * (0.42f + smooth * (0.5f + 0.25f * sin(phase * 2.3f)))
            canvas.save()
            canvas.translate(x, h)
            canvas.scale(w * 0.3f, tall)
            canvas.drawCircle(0f, 0f, 1f, paint)
            canvas.restore()
        }

        wave.rewind()
        val mid = h * 0.62f
        for (step in 0..60) {
            val f = step / 60f
            val envelope = sin(f * PI.toFloat())
            val y = mid + envelope * h * 0.26f * smooth * sin(f * 14f - t * 7f)
            val x = w * (0.2f + 0.6f * f)
            if (step == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
        }
        line.strokeWidth = h * 0.02f + h * 0.02f * smooth
        canvas.drawPath(wave, line)
        postInvalidateOnAnimation()
    }
}
