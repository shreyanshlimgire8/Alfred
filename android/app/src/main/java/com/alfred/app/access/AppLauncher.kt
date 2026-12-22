package com.alfred.app.access

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

/** Finds and opens installed apps by name. */
class AppLauncher(private val context: Context, private val starter: Context? = null) {
    private val pm = context.packageManager

    @Suppress("DEPRECATION")
    fun apps(): List<AppEntry> {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(query, 0)
            .mapNotNull { info ->
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) null else AppEntry(label, info.activityInfo.packageName)
            }
            .distinctBy { it.packageName }
    }

    /** The intent that opens the app called [spoken], or null plus what went wrong. */
    fun launchIntent(spoken: String): Pair<Intent?, String?> {
        val entry = AppMatcher.best(spoken, apps()) ?: return null to "I could not find an app called $spoken."
        val intent = pm.getLaunchIntentForPackage(entry.packageName)
            ?: return null to "I could not open ${entry.label}."
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return intent to null
    }

    /** Opens the app. Returns null on success, or a short description of what went wrong. */
    fun open(spoken: String): String? {
        val (intent, problem) = launchIntent(spoken)
        if (intent == null) return problem ?: "I could not open that."
        return try {
            (starter ?: context).startActivity(intent)
            null
        } catch (e: ActivityNotFoundException) {
            "I could not open $spoken."
        } catch (e: SecurityException) {
            "Android would not let me open $spoken from the background."
        }
    }
}
