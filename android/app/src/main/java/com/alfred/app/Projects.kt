package com.alfred.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray
import org.json.JSONObject

data class Project(val id: String, val name: String, val instructions: String)

/** Custom instructions for every chat, and projects with their own that chats belong to. */
object Projects {
    private fun prefs(context: Context) = context.getSharedPreferences("alfred_projects", Context.MODE_PRIVATE)

    fun list(context: Context): List<Project> = runCatching {
        val array = JSONArray(prefs(context).getString("list", "[]"))
        (0 until array.length()).map {
            val o = array.getJSONObject(it)
            Project(o.getString("id"), o.getString("name"), o.getString("instructions"))
        }
    }.getOrDefault(emptyList())

    fun save(context: Context, projects: List<Project>) {
        val array = JSONArray()
        projects.forEach {
            array.put(JSONObject().put("id", it.id).put("name", it.name).put("instructions", it.instructions))
        }
        prefs(context).edit().putString("list", array.toString()).apply()
    }

    fun custom(context: Context): String = prefs(context).getString("custom", "").orEmpty()

    fun setCustom(context: Context, text: String) = prefs(context).edit().putString("custom", text).apply()

    fun current(context: Context): String = prefs(context).getString("current", "").orEmpty()

    fun use(context: Context, id: String) = prefs(context).edit().putString("current", id).apply()

    /** A new chat belongs to the project in use. */
    fun bind(context: Context, conversation: String) =
        prefs(context).edit().putString("chat_$conversation", current(context)).apply()

    /** Opening a chat brings its project back. */
    fun open(context: Context, conversation: String) =
        use(context, prefs(context).getString("chat_$conversation", "").orEmpty())

    /** What is sent with each message. */
    fun instructions(context: Context): String {
        val project = list(context).firstOrNull { it.id == current(context) }
        val parts = ArrayList<String>()
        if (custom(context).isNotBlank()) parts.add(custom(context).trim().take(1200))
        if (project != null) parts.add("Project \"${project.name}\": ${project.instructions.trim()}".take(1300))
        return parts.joinToString("\n\n")
    }
}

@Composable
fun ProjectsScreen(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var custom by remember { mutableStateOf(Projects.custom(context)) }
    var projects by remember { mutableStateOf(Projects.list(context)) }
    var current by remember { mutableStateOf(Projects.current(context)) }
    fun change(next: List<Project>) {
        projects = next
        Projects.save(context, next)
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Manor.Night).safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("\u2190  Back", color = Manor.Gold, fontSize = 15.sp, modifier = Modifier.clickable(onClick = onClose))
            Text("Instructions", fontFamily = Serif, fontSize = 30.sp, color = Manor.Ivory)
            OutlinedTextField(
                custom, { custom = it; Projects.setCustom(context, it) }, modifier = Modifier.fillMaxWidth(), minLines = 3,
                label = { Text("How Alfred should behave in every chat") },
            )
            Text("Projects", fontFamily = Serif, fontSize = 30.sp, color = Manor.Ivory)
            Text("The one marked In use applies to new chats, and each chat remembers its own.", color = Manor.Muted, fontSize = 13.sp)
            projects.forEach { project ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Manor.Panel).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    fun edit(next: Project) = change(projects.map { if (it.id == next.id) next else it })
                    OutlinedTextField(
                        project.name, { edit(project.copy(name = it)) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Name") },
                    )
                    OutlinedTextField(
                        project.instructions, { edit(project.copy(instructions = it)) }, modifier = Modifier.fillMaxWidth(),
                        minLines = 3, label = { Text("Project instructions and notes") },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        val used = current == project.id
                        Text(
                            if (used) "In use \u2713" else "Use", color = Manor.Gold, fontSize = 14.sp,
                            modifier = Modifier.clickable {
                                current = if (used) "" else project.id
                                Projects.use(context, current)
                            }.padding(6.dp),
                        )
                        Text(
                            "Delete", color = Manor.Danger, fontSize = 14.sp,
                            modifier = Modifier.clickable { change(projects.filter { it.id != project.id }) }.padding(6.dp),
                        )
                    }
                }
            }
            Text(
                "+ New project", color = Manor.Gold, fontSize = 15.sp,
                modifier = Modifier.clickable {
                    change(projects + Project(System.currentTimeMillis().toString(), "New project", ""))
                }.padding(8.dp),
            )
        }
    }
}
