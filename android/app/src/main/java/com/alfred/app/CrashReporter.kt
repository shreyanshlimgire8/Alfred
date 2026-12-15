package com.alfred.app

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import java.io.File

/**
 * There is no computer to read the phone's log, so crashes are written to a file and shown on the next
 * launch with a Copy button. A "breadcrumb" records which risky step was running; if the app dies inside
 * the speech engine (a native crash that no code can catch) the breadcrumb is the only clue.
 */
object CrashReporter {
    private const val CRASH_FILE = "last_crash.txt"
    private const val CRUMB_FILE = "last_step.txt"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(app.filesDir, CRASH_FILE).writeText(
                    "Thread: ${thread.name}\n" + error.stackTraceToString().take(6000),
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Remember which risky step is starting. Clear it with [clearBreadcrumb] when it ends normally. */
    fun breadcrumb(context: Context, step: String) {
        runCatching { File(context.applicationContext.filesDir, CRUMB_FILE).writeText(step) }
    }

    fun clearBreadcrumb(context: Context) {
        runCatching { File(context.applicationContext.filesDir, CRUMB_FILE).delete() }
    }

    /** A report about the previous run, or null if it ended normally. */
    fun pendingReport(context: Context): String? {
        val dir = context.applicationContext.filesDir
        val crash = File(dir, CRASH_FILE).takeIf { it.exists() }?.readText()
        val step = File(dir, CRUMB_FILE).takeIf { it.exists() }?.readText()
        if (crash == null && step == null) return null
        return buildString {
            appendLine("Alfred ${BuildConfigLike.VERSION} on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
            if (step != null) appendLine("Last risky step: $step")
            if (crash != null) {
                appendLine(crash)
            } else {
                appendLine(
                    "No error was recorded. If you did not close the app yourself, it most likely crashed " +
                        "inside the speech engine.",
                )
            }
        }
    }

    fun clear(context: Context) {
        val dir = context.applicationContext.filesDir
        File(dir, CRASH_FILE).delete()
        File(dir, CRUMB_FILE).delete()
    }
}

/** Version text for crash reports (no generated BuildConfig is used in this project). */
object BuildConfigLike {
    const val VERSION = "0.4"
}

@Composable
fun CrashDialog(report: String, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Alfred closed unexpectedly") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Tap Copy and paste this into the chat so it can be fixed.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Text(report.take(1500), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(report)) }) { Text("Copy") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Dismiss") } },
    )
}
