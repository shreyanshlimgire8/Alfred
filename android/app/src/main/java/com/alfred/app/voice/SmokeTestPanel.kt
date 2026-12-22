package com.alfred.app.voice

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay

/**
 * Chat voice choice with timing of the last reply, wake word and hands-free controls, Alfred's voice speed
 * setting, and one-part-at-a-time checks. If Alfred closes during a check, the crash box on the next launch
 * names the part that was running.
 */
@Composable
fun SmokeTestPanel(state: LabState, onRun: (Smoke) -> Unit) {
    val ctx = LocalContext.current
    val vm: VoiceLabViewModel = viewModel()
    val voiceSettings = remember { VoiceSettingsRepository(ctx) }
    var chatVoice by remember { mutableStateOf(voiceSettings.chatVoice) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }
    val timing = remember(tick) { ReplyTiming.summary() }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onRun(Smoke.MIC)
    }
    val idle = state.smokeRunning == null && !state.listening && state.playingSid == null

    Text("Voice in chat", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Replies are spoken while they are still being written. The phone's voice starts almost at once. " +
                    "Alfred's voice (the one chosen below) sounds better but needs a second or two for each piece " +
                    "on many phones, so there can be short pauses. This voice is also used for hands-free answers.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = chatVoice == "phone",
                    onClick = {
                        chatVoice = "phone"
                        voiceSettings.chatVoice = "phone"
                        AlfredSpeaker.get(ctx).release() // frees the memory Alfred's voice was using
                    },
                    label = { Text("Phone voice (instant)") },
                )
                FilterChip(
                    selected = chatVoice == "alfred",
                    onClick = {
                        chatVoice = "alfred"
                        voiceSettings.chatVoice = "alfred"
                    },
                    label = { Text("Alfred's voice") },
                )
            }
            Text(
                timing ?: "Send a message by voice in chat, then come back here to see where the time went.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    WakeWordPanel(vm)
    HandsFreePanel()
    com.alfred.app.access.AccessibilityPanel()
    PronunciationPanel()

    Text("Crash check and voice speed", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Alfred's voice uses ${state.ttsThreads} processor threads. Phones with a few fast and many slow cores " +
                    "are often quicker with fewer. Pick 2, 3 or 4, play a voice in step 3 each time, and keep the " +
                    "setting with the lowest \"x real time\" (below 1.00 means no pauses).",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2, 3, 4).forEach { n ->
                    FilterChip(
                        selected = state.ttsThreads == n,
                        onClick = { vm.setTtsThreads(n) },
                        enabled = idle,
                        label = { Text("$n threads") },
                    )
                }
            }
            Text(
                "Tests one part at a time with a tiny job. Go from the top. If Alfred closes, reopen it and the " +
                    "box that appears names the part that was running.",
                style = MaterialTheme.typography.bodySmall,
            )
            Smoke.values().forEach { test ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(test.label, style = MaterialTheme.typography.bodyLarge)
                        val result = state.smoke[test.key]
                        when {
                            state.smokeRunning == test.key -> Text("Running...", style = MaterialTheme.typography.bodySmall)
                            result != null -> Text(result, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    FilledTonalButton(
                        enabled = idle,
                        onClick = {
                            val needsMic = test == Smoke.MIC &&
                                ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                            if (needsMic) micLauncher.launch(Manifest.permission.RECORD_AUDIO) else onRun(test)
                        },
                    ) { Text("Test") }
                }
            }
        }
    }
}
