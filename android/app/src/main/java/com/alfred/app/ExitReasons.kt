package com.alfred.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What Android recorded about how earlier runs ended. [hasFault] is true for crashes, native crashes and ANRs. */
internal data class ExitReport(val hasFault: Boolean, val text: String)

/**
 * Android keeps a short history of how each run of the app ended (Android 11 and newer). For a native
 * crash that history can include the crash dump, which holds the abort message the Java crash handler
 * never sees. This is the main clue when the speech engine kills the app.
 */
@RequiresApi(Build.VERSION_CODES.R)
internal object ExitReasons {
    private const val SEEN_FILE = "last_exit_seen.txt"

    private val FAULTS = setOf(
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
    )

    private fun recent(context: Context): List<ApplicationExitInfo> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
    }

    private fun seenUpTo(context: Context): Long =
        runCatching { File(context.filesDir, SEEN_FILE).readText().trim().toLong() }.getOrDefault(0L)

    /** Exits not yet shown to the user, or null if there are none. */
    fun freshReport(context: Context): ExitReport? {
        val seen = seenUpTo(context)
        val fresh = recent(context).filter { it.timestamp > seen }
        if (fresh.isEmpty()) return null
        return ExitReport(fresh.any { it.reason in FAULTS }, render(fresh))
    }

    /** The last few exits, newest first, whether or not they were shown before. */
    fun recentText(context: Context): String = render(recent(context))

    /** Remember that everything up to now has been shown. */
    fun markSeen(context: Context) {
        val newest = recent(context).maxOfOrNull { it.timestamp } ?: return
        runCatching { File(context.filesDir, SEEN_FILE).writeText(newest.toString()) }
    }

    private fun render(list: List<ApplicationExitInfo>): String {
        var cluesShown = false
        return list.joinToString("\n") { info ->
            val line = describe(info)
            if (!cluesShown && info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                cluesShown = true
                line + "\n" + nativeClues(info)
            } else {
                line
            }
        }
    }

    private fun reasonName(reason: Int) = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF (the app ended itself)"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED (killed by a signal)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY (killed to free memory)"
        ApplicationExitInfo.REASON_CRASH -> "CRASH (uncaught Java or Kotlin error)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE (crash inside native code)"
        ApplicationExitInfo.REASON_ANR -> "ANR (stopped responding)"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        14 -> "FREEZER"
        15 -> "PACKAGE_STATE_CHANGE"
        16 -> "PACKAGE_UPDATED"
        else -> "UNKNOWN ($reason)"
    }

    private fun signalName(signal: Int) = when (signal) {
        4 -> "SIGILL (illegal instruction)"
        6 -> "SIGABRT (the native code aborted on purpose)"
        7 -> "SIGBUS"
        8 -> "SIGFPE"
        9 -> "SIGKILL"
        11 -> "SIGSEGV (bad memory access)"
        else -> "signal $signal"
    }

    private fun describe(info: ApplicationExitInfo): String = buildString {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(info.timestamp))
        append(time).append("  ").append(reasonName(info.reason))
        if (info.reason == ApplicationExitInfo.REASON_SIGNALED || info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
            append(", ").append(signalName(info.status))
        } else {
            append(", status ").append(info.status)
        }
        info.description?.takeIf { it.isNotBlank() }?.let { append(", note: ").append(it) }
        if (info.rss > 0) append(", memory ").append(info.rss / 1024).append(" MB")
    }

    /**
     * The crash dump of a native crash is a binary file, but the abort message and the names of the
     * libraries involved are readable text inside it. Pull out those readable pieces.
     */
    private fun nativeClues(info: ApplicationExitInfo): String {
        val raw = runCatching {
            info.traceInputStream?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (out.size() < 1_000_000) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return "(Android did not keep a crash dump for this exit.)"

        val runs = mutableListOf<String>()
        val current = StringBuilder()
        for (b in raw) {
            val c = b.toInt() and 0xff
            if (c in 32..126) {
                current.append(c.toChar())
            } else {
                if (current.length >= 5) runs.add(current.toString())
                current.setLength(0)
            }
        }
        if (current.length >= 5) runs.add(current.toString())

        val distinct = runs.distinct()
        val strongWords = listOf("abort", "signal", "what()", "terminat", "check failed", "exception", "error", "fatal")
        val libraryWords = listOf("sherpa", "onnx", "espeak", "kokoro", "silero")
        val strong = distinct.filter { r -> strongWords.any { r.contains(it, ignoreCase = true) } }
        val libraries = distinct.filter { r ->
            r !in strong && libraryWords.any { r.contains(it, ignoreCase = true) }
        }
        val text = buildString {
            appendLine("Crash dump clues:")
            appendLine(strong.joinToString("\n").take(1500))
            if (libraries.isNotEmpty()) {
                appendLine("Speech library lines:")
                appendLine(libraries.joinToString("\n").take(1000))
            }
        }
        return if (strong.isEmpty() && libraries.isEmpty()) "(The crash dump had no readable clues.)" else text
    }
}
