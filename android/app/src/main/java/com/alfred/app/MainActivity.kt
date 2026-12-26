package com.alfred.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.alfred.app.voice.ModelManager
import com.alfred.app.voice.WakeModels
import com.alfred.app.voice.WakeSettings
import com.alfred.app.voice.WakeWordService

class MainActivity : ComponentActivity() {
    companion object {
        /** Set on the intent the wake word service sends: start listening for a command straight away. */
        const val EXTRA_WAKE = "alfred_wake"
    }

    private val alfred: AlfredViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReporter.install(this)
        val previousRun = CrashReporter.pendingReport(this)
        setContent {
            var report by rememberSaveable { mutableStateOf(previousRun) }
            AlfredApp()
            report?.let { text ->
                CrashDialog(text) {
                    CrashReporter.clear(this@MainActivity)
                    report = null
                }
            }
        }
        restoreWakeWord()
        handleWake(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWake(intent)
    }

    override fun onResume() {
        super.onResume()
        WakeWordService.appVisible = true
        WakeWordService.clearHeardNotification(this)
    }

    override fun onPause() {
        WakeWordService.appVisible = false
        super.onPause()
    }

    /** After a restart of the phone or the app, bring the wake word back if it was on. Needs Alfred in view. */
    private fun restoreWakeWord() {
        val allowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (allowed && WakeSettings(this).enabled && ModelManager(this).isInstalled(WakeModels.KWS)) {
            runCatching { WakeWordService.start(this) }
        }
    }

    private fun handleWake(incoming: Intent?) {
        val wakeIntent = incoming ?: return
        // Also opened by the phone's assistant gesture when Alfred is the default assistant.
        val assist = wakeIntent.action == Intent.ACTION_ASSIST
        if (!assist && !wakeIntent.getBooleanExtra(EXTRA_WAKE, false)) return
        if (assist) wakeIntent.action = null
        wakeIntent.removeExtra(EXTRA_WAKE)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        window.decorView.post {
            if (!alfred.state.listening) alfred.toggleMic()
        }
    }
}
