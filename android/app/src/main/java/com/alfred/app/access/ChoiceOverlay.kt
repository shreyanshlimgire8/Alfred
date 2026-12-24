package com.alfred.app.access

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.alfred.app.Voice
import com.alfred.app.voice.FastListener
import com.alfred.app.voice.OrbView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * A pop-up that asks the owner to choose, for example between two contacts with the same name. It is drawn by
 * the accessibility service (no extra permission) or, without it, over other apps if that is allowed.
 */
class ChoiceOverlay(private val context: Context, private val service: AlfredAccessibilityService?) {
    fun canShow(): Boolean = service != null || Settings.canDrawOverlays(context)

    /** Returns the chosen option, or null if the owner cancelled, did not answer in 90 seconds or it cannot be shown. */
    suspend fun ask(question: String, options: List<String>, speak: Boolean = true): String? {
        if (!canShow() || options.isEmpty()) return null
        // Answer by tapping or just by saying it, whichever comes first.
        return withTimeoutOrNull(90_000) {
            coroutineScope {
                val picked = CompletableDeferred<String?>()
                val tap = launch { picked.complete(show(question, options)) }
                val voice = launch(Dispatchers.IO) {
                    if (speak) sayAloud(question + " " + options.take(4).joinToString(", or "))
                    val ears = FastListener(context)
                    var failures = 0
                    while (isActive && !picked.isCompleted && failures < 3) {
                        val result = ears.listen(8_000, { isActive && !picked.isCompleted }, {}, {})
                        if (result is FastListener.Result.Unavailable) {
                            failures++
                            delay(500)
                        } else if (result is FastListener.Result.Heard) {
                            val choice = VoiceChoice.match(result.text, options)
                            if (choice != null) picked.complete(choice.option)
                        }
                    }
                }
                val answer = picked.await()
                tap.cancel()
                voice.cancel()
                answer
            }
        }
    }

    /** Speaks with the voice chosen for chat and waits until it has finished, so it does not hear itself. */
    private suspend fun sayAloud(text: String) {
        val v = withContext(Dispatchers.Main) {
            val v = voice ?: Voice(context.applicationContext, {}, {}, {}, {}).also { voice = it }
            v.speak(text)
            v
        }
        var waited = 0
        delay(400)
        while (v.isSpeaking() && waited < 12_000) {
            delay(100)
            waited += 100
        }
    }

    private suspend fun show(question: String, options: List<String>): String? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val host: Context = service ?: context
            val windows = host.getSystemService(WindowManager::class.java)
            val density = host.resources.displayMetrics.density
            fun dp(v: Int) = (v * density).toInt()
            var root: View? = null

            fun close(result: String?) {
                root?.let { runCatching { windows.removeView(it) } }
                root = null
                if (cont.isActive) cont.resume(result)
            }

            fun pill(label: String, strong: Boolean, onTap: () -> Unit) = TextView(host).apply {
                text = label
                textSize = 16f
                setTextColor(if (strong) GOLD else IVORY)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = GradientDrawable().apply {
                    setColor(if (strong) 0x33C8A45C else 0x22FFFFFF)
                    cornerRadius = dp(14).toFloat()
                    setStroke(dp(1), 0x66C8A45C)
                }
                isClickable = true
                setOnClickListener { onTap() }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) }
            }

            val list = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
            options.take(8).forEach { option -> list.addView(pill(option, true) { close(option) }) }
            list.addView(pill("Cancel", false) { close(null) })

            val card = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(16), dp(18), dp(16))
                background = GradientDrawable().apply {
                    setColor(0xF2121418.toInt())
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), 0x66C8A45C)
                }
                addView(TextView(host).apply {
                    text = "ALFRED ASKS"
                    setTextColor(GOLD)
                    textSize = 11f
                    letterSpacing = 0.2f
                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                })
                addView(TextView(host).apply {
                    text = question
                    setTextColor(IVORY)
                    textSize = 18f
                    setPadding(0, dp(6), 0, dp(6))
                })
                // Moves with your voice: you can just say the answer.
                addView(
                    OrbView(host).apply { mode = OrbView.Mode.LISTENING },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88)),
                )
                addView(ScrollView(host).apply { addView(list) })
            }

            val type = if (service != null) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            val params = WindowManager.LayoutParams(
                host.resources.displayMetrics.widthPixels - dp(32),
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.CENTER
            }
            try {
                windows.addView(card, params)
                root = card
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(null)
                return@suspendCancellableCoroutine
            }
            cont.invokeOnCancellation {
                Handler(Looper.getMainLooper()).post { root?.let { runCatching { windows.removeView(it) } } }
            }
        }
    }

    private companion object {
        @Volatile var voice: Voice? = null

        const val GOLD = 0xFFC8A45C.toInt()
        const val IVORY = 0xFFEDE6D6.toInt()
    }
}
