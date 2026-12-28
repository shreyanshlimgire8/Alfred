package com.alfred.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import com.alfred.app.voice.HandsFree
import com.alfred.app.voice.WakeStatus
import com.alfred.app.voice.WakeWordService
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Starts a spoken conversation in the pop-up sheet, over whatever app is open. */
object Talk {
    private val running = AtomicBoolean(false)
    private val BUSY = setOf("Listening to you", "Alfred is answering", "Live conversation")

    private fun canPopUp(context: Context): Boolean =
        Settings.canDrawOverlays(context) && HandsFree.missing(context) == null &&
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun start(context: Context) {
        val app = context.applicationContext
        ClientHints.init(app)
        if (!canPopUp(app)) {
            // Something is missing, so open Alfred where it can be seen and allowed.
            app.startActivity(
                Intent(app, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_WAKE, true),
            )
            return
        }
        if (WakeStatus.running && WakeStatus.state in BUSY) return
        if (!running.compareAndSet(false, true)) return
        // The wake word listener lets go of the microphone while Alfred counts as visible.
        val wasVisible = WakeWordService.appVisible
        WakeWordService.appVisible = true
        thread(name = "alfred-talk") {
            val handsFree = HandsFree(app)
            try {
                if (WakeStatus.running) Thread.sleep(700)
                handsFree.converse({ true })
            } catch (e: Throwable) {
                android.util.Log.w("AlfredTalk", "The conversation failed", e)
            } finally {
                runCatching { handsFree.release() }
                WakeWordService.appVisible = wasVisible
                running.set(false)
            }
        }
    }
}

/** What the assistant gesture opens: nothing visible, just the pop-up over the app you were in. */
class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Talk.start(this)
        finish()
    }
}
