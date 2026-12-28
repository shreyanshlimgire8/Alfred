package com.alfred.app.access

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.alfred.app.Line
import com.alfred.app.PhoneContextSection
import com.alfred.app.Section
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The last phone tasks, kept only on this phone, to see where one went wrong. */
object TaskLog {
    private const val PREFS = "task_log"
    private const val KEY = "entries"
    private const val MAX = 20

    data class Entry(val at: Long, val goal: String, val ok: Boolean, val message: String, val steps: List<String>) {
        fun text(): String {
            val time = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(at))
            val result = if (ok) "OK" else "FAILED"
            return "$time $result\nTask: $goal\nResult: $message\n" + steps.joinToString("\n") { "- $it" }
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(context: Context): List<Entry> = runCatching {
        val array = JSONArray(prefs(context).getString(KEY, null) ?: "[]")
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            val steps = o.getJSONArray("steps")
            Entry(
                o.getLong("at"), o.getString("goal"), o.getBoolean("ok"), o.getString("message"),
                List(steps.length()) { steps.getString(it) },
            )
        }
    }.getOrDefault(emptyList())

    /** Newest first. */
    @Synchronized
    fun add(context: Context, goal: String, ok: Boolean, message: String, steps: List<String>) {
        val entries = listOf(Entry(System.currentTimeMillis(), goal, ok, message, steps)) + all(context)
        val array = JSONArray()
        entries.take(MAX).forEach { e ->
            array.put(
                JSONObject().put("at", e.at).put("goal", e.goal).put("ok", e.ok).put("message", e.message)
                    .put("steps", JSONArray(e.steps)),
            )
        }
        prefs(context).edit().putString(KEY, array.toString()).apply()
    }

    fun clear(context: Context) = prefs(context).edit().remove(KEY).apply()
}

/** Remembers the steps of a task as the agent reports them. */
class LoggingPlanner(private val inner: Planner) : Planner {
    var steps: List<String> = emptyList()
        private set

    override suspend fun next(goal: String, screen: ScreenView, history: List<String>, step: Int): AgentAction {
        steps = history.toList()
        val action = inner.next(goal, screen, history, step)
        steps = steps + "chose: ${action.describe()}"
        return action
    }
}

@Composable
fun TaskLogSection() {
    val context = LocalContext.current
    var entries by remember { mutableStateOf(TaskLog.all(context)) }
    var openAt by remember { mutableStateOf(0L) }
    var armedAt by remember { mutableStateOf(0L) }
    Section("TASK LOG") {
        if (entries.isEmpty()) Line("No phone tasks yet", "") {}
        entries.forEach { e ->
            Line(e.goal.take(80), if (openAt == e.at) e.text() else (if (e.ok) "Done" else e.message)) {
                TextButton(onClick = { openAt = if (openAt == e.at) 0L else e.at }) {
                    Text(if (openAt == e.at) "Hide" else "Show")
                }
            }
            // Only tasks done step by step can be replayed. Two taps, because a task may send something.
            if (openAt == e.at && e.steps.isNotEmpty()) {
                TextButton(
                    onClick = {
                        if (armedAt != e.at) {
                            armedAt = e.at
                        } else {
                            armedAt = 0L
                            CoroutineScope(Dispatchers.Main).launch {
                                PhoneControl.runTask(context.applicationContext, e.goal)
                            }
                        }
                    },
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) { Text(if (armedAt == e.at) "Tap again to run it" else "Run again") }
            }
        }
        if (entries.isNotEmpty()) {
            TextButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    val all = entries.joinToString("\n\n") { it.text() }
                    clipboard.setPrimaryClip(ClipData.newPlainText("Alfred task log", all))
                },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text("Copy all") }
            TextButton(
                onClick = { TaskLog.clear(context); entries = emptyList() },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text("Clear") }
        }
    }
}

@Composable
fun DefaultAssistantSection() {
    PhoneContextSection()
    val context = LocalContext.current
    Section("DEFAULT ASSISTANT") {
        Line("Open Alfred with the assistant gesture", "Choose Alfred as the digital assistant app") {
            TextButton(
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                },
            ) { Text("Set") }
        }
    }
}
