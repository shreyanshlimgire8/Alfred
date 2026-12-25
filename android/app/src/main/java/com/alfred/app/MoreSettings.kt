package com.alfred.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alfred.app.voice.LiveSession
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Settings for live voice, memory, a model per kind of work and the Gemini usage dashboard. */
@Composable
fun MoreSettings() {
    LiveVoice()
    MemorySection()
    TaskModels()
    UsageSection()
}

@Composable
private fun LiveVoice() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(LiveSession.isEnabled(ctx)) }
    Section("LIVE VOICE") {
        Line(
            "Gemini 4 Live (beta)",
            "After the wake word, talk in real time and interrupt at any moment. Uses Google's voice; " +
                "your audio goes to Google.",
        ) {
            Switch(checked = on, onCheckedChange = { on = it; LiveSession.setEnabled(ctx, it) })
        }
    }
}

@Composable
private fun MemorySection() {
    var items by remember { mutableStateOf(ClientHints.memories()) }
    var draft by remember { mutableStateOf("") }
    Section("MEMORY") {
        if (items.isEmpty()) Line("Nothing yet", "Say \"remember that...\" or add it here") {}
        items.forEach { fact ->
            Line(fact, "") {
                TextButton(onClick = { ClientHints.forget(fact); items = ClientHints.memories() }) { Text("Forget") }
            }
        }
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(200) },
                placeholder = { Text("e.g. My best friend is Raj") },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { ClientHints.remember(draft); draft = ""; items = ClientHints.memories() },
                enabled = draft.isNotBlank(),
            ) { Text("Add") }
        }
    }
}

@Composable
private fun TaskModels() {
    Section("MODEL FOR EACH TASK") {
        ClientHints.TASKS.forEach { (task, title) ->
            var open by remember { mutableStateOf(false) }
            var chosen by remember { mutableStateOf(ClientHints.taskModel(task)) }
            Line(title, if (chosen == "auto") "Uses the model chosen above" else "") {
                Box {
                    TextButton(onClick = { open = true }) {
                        Text(MODELS.firstOrNull { it.first == chosen }?.second?.substringBefore(":") ?: chosen)
                    }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        MODELS.forEach { (id, label) ->
                            DropdownMenuItem(
                                text = { Text(label.substringBefore(":")) },
                                onClick = {
                                    chosen = id
                                    ClientHints.setTaskModel(task, id)
                                    open = false
                                },
                            )
                        }
                    }
                }
            }
        }
        TextButton(
            onClick = { ClientHints.TASKS.forEach { ClientHints.setTaskModel(it.first, "auto") } },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text("Reset all to Auto (reopen Settings to see it)") }
    }
}

@Composable
private fun UsageSection() {
    val ctx = LocalContext.current
    var rows by remember { mutableStateOf<List<UsageRow>?>(null) }
    var note by remember { mutableStateOf("Loading...") }
    var refresh by remember { mutableStateOf(0) }
    var updated by remember { mutableStateOf("") }
    var limitFor by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(refresh) {
        val loaded = Usage.load(ctx)
        if (loaded == null) {
            note = "Could not load usage"
        } else {
            rows = loaded
            updated = java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a"))
        }
    }

    limitFor?.let { model ->
        var text by remember { mutableStateOf(ClientHints.dailyLimit(model).takeIf { it > 0 }?.toString() ?: "") }
        AlertDialog(
            onDismissRequest = { limitFor = null },
            title = { Text("Daily request limit") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Copy the number for $model from Google AI Studio. Remaining is then an estimate.")
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.filter(Char::isDigit).take(7) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { ClientHints.setDailyLimit(model, text.toIntOrNull() ?: 0); limitFor = null }) {
                    Text("Save")
                }
            },
            dismissButton = { TextButton(onClick = { limitFor = null }) { Text("Cancel") } },
        )
    }

    Section("GEMINI USAGE") {
        val loaded = rows
        if (loaded == null) {
            Line(note, "") {}
        } else {
            // Google's daily quota starts again at midnight US Pacific time.
            val pacific = ZoneId.of("America/Los_Angeles")
            val dayStart = LocalDate.now(pacific).atStartOfDay(pacific).toInstant()
            val minuteAgo = Instant.now().minusSeconds(60)
            if (loaded.isEmpty()) Line("No requests recorded yet", "") {}
            loaded.groupBy { it.model }.forEach { (model, all) ->
                val today = all.filter { it.at >= dayStart }
                val minute = all.filter { it.at >= minuteAgo }
                val limited = today.count { it.status == 429 }
                val used = today.count { it.status < 400 }
                val limit = ClientHints.dailyLimit(model)
                Line(
                    model,
                    "Today: $used requests, ${today.sumOf { it.input }} tokens in, ${today.sumOf { it.output }} out\n" +
                        "Last minute: ${minute.size} requests, ${minute.sumOf { it.input }} tokens in" +
                        (if (limited > 0) "\nRate limited $limited times today" else ""),
                ) {
                    TextButton(onClick = { limitFor = model }) { Text("Limit") }
                }
                if (limit > 0) {
                    val share = (used.toFloat() / limit).coerceIn(0f, 1f)
                    Column(Modifier.padding(horizontal = 18.dp)) {
                        LinearProgressIndicator(
                            progress = { share },
                            modifier = Modifier.fillMaxWidth(),
                            color = if (share < 0.7f) Manor.Gold else Manor.Danger,
                        )
                        Text(
                            "About ${(limit - used).coerceAtLeast(0)} of $limit left today (estimate from your limit)",
                            color = Manor.Muted,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
            WeekChart(loaded)
        }
        TextButton(onClick = { refresh++ }, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(if (updated.isEmpty()) "Refresh" else "Refresh (updated $updated)")
        }
    }
}

/** Tokens per day for the last seven days. */
@Composable
private fun WeekChart(rows: List<UsageRow>) {
    val zone = ZoneId.systemDefault()
    val days = (6 downTo 0).map { LocalDate.now(zone).minusDays(it.toLong()) }
    val totals = days.map { day ->
        rows.filter { it.at.atZone(zone).toLocalDate() == day }.sumOf { it.input + it.output }
    }
    val most = totals.maxOrNull()?.coerceAtLeast(1) ?: 1
    Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
        Text("Tokens per day, last 7 days (peak $most)", color = Manor.Muted, fontSize = 12.sp)
        Row(
            Modifier.fillMaxWidth().height(96.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            days.zip(totals).forEach { (day, total) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.fillMaxWidth().height((4 + 68 * total / most.toFloat()).dp)
                            .clip(RoundedCornerShape(6.dp)).background(AccentBrush),
                    )
                    Text(day.dayOfWeek.name.take(1), color = Manor.Muted, fontSize = 10.sp)
                }
            }
        }
    }
}
