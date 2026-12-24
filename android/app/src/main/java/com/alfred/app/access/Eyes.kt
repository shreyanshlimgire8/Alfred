package com.alfred.app.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.util.Base64
import android.view.Display
import com.alfred.app.ApiException
import com.alfred.app.ClientHints
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Lets phone control see the screen for things the element list can't tell, such as which photo is best.
 * A picture of the screen is sent to Gemini only for goals about pictures or what is on screen.
 */
class Eyes(private val service: AlfredAccessibilityService, private val api: AssistApi) {
    private class Shot(val data: String, val width: Int, val height: Int)

    private var taps = 0

    /** The next step judged by looking, or null to carry on from the element list. */
    suspend fun act(goal: String, history: List<String>): AgentAction? {
        if (!VISUAL.containsMatchIn(goal)) return null
        val shot = capture() ?: return null
        val answer = try {
            val about = ClientHints.memories().joinToString("; ").take(2000)
            api.agentLook(goal, shot.data, history, about, taps)
        } catch (e: ApiException) {
            return null
        }
        return when (answer["type"]?.jsonPrimitive?.contentOrNull) {
            "tap_at" -> {
                val x = answer["x"]?.jsonPrimitive?.intOrNull
                val y = answer["y"]?.jsonPrimitive?.intOrNull
                if (x == null || y == null || taps >= 2) {
                    null
                } else {
                    taps++
                    tap(x / 1000f * shot.width, y / 1000f * shot.height)
                    delay(1_500)
                    AgentAction.Wait
                }
            }
            "done" -> AgentAction.Done(answer["message"]?.jsonPrimitive?.contentOrNull ?: "Done.")
            else -> null
        }
    }

    private fun tap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        service.dispatchGesture(gesture, null, null)
    }

    private suspend fun capture(): Shot? {
        if (Build.VERSION.SDK_INT < 30) return null
        return suspendCancellableCoroutine { cont ->
            val callback = object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    val buffer = screenshot.hardwareBuffer
                    val shot = runCatching {
                        val hardware = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)!!
                        val soft = hardware.copy(Bitmap.Config.ARGB_8888, false)
                        val small = Bitmap.createScaledBitmap(soft, 720, soft.height * 720 / soft.width, true)
                        val bytes = ByteArrayOutputStream()
                        small.compress(Bitmap.CompressFormat.JPEG, 70, bytes)
                        Shot(Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP), soft.width, soft.height)
                    }.getOrNull()
                    buffer.close()
                    cont.resume(shot)
                }

                override fun onFailure(errorCode: Int) {
                    cont.resume(null)
                }
            }
            try {
                service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, callback)
            } catch (e: Exception) {
                cont.resume(null) // the service needs switching off and on again after an update
            }
        }
    }

    private companion object {
        val VISUAL = Regex(
            "\\b(photos?|pictures?|pics?|images?|selfies?|screenshot|wallpaper|gallery|look at|on (my|the) screen)\\b",
            RegexOption.IGNORE_CASE,
        )
    }
}
