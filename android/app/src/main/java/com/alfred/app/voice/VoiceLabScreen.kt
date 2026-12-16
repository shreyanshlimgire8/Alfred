package com.alfred.app.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

private fun mb(bytes: Long) = "%.0f MB".format(bytes / 1_048_576.0)

private fun isMetered(context: Context): Boolean =
    (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

@Composable
fun VoiceLabScreen(onBack: () -> Unit, vm: VoiceLabViewModel = viewModel()) {
    BackHandler(onBack = onBack)
    val s = vm.state
    val states by vm.models.states.collectAsState()
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var confirmMobileData by remember { mutableStateOf<ModelSpec?>(null) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.toggleListen() else vm.setError("Microphone permission is needed for the hearing test.")
    }
    val onListen: () -> Unit = {
        if (s.listening || ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            vm.toggleListen()
        } else {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val startDownload: (ModelSpec) -> Unit = { spec ->
        if (isMetered(ctx)) confirmMobileData = spec else vm.download(spec)
    }

    confirmMobileData?.let { spec ->
        AlertDialog(
            onDismissRequest = { confirmMobileData = null },
            title = { Text("Use mobile data?") },
            text = { Text("You are not on an unmetered Wi-Fi connection. ${spec.title} is about ${mb(spec.downloadBytes)}.") },
            confirmButton = { TextButton(onClick = { vm.download(spec); confirmMobileData = null }) { Text("Download anyway") } },
            dismissButton = { TextButton(onClick = { confirmMobileData = null }) { Text("Wait for Wi-Fi") } },
        )
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Voice Lab", style = MaterialTheme.typography.headlineSmall)
        }
        Text(
            "Everything here runs on your phone. Download the models once on Wi-Fi, then test how well Alfred " +
                "hears you and listen to the British voices before choosing one.",
            style = MaterialTheme.typography.bodyMedium,
        )
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Text("1. Voice models", style = MaterialTheme.typography.titleMedium)
        VoiceModels.all.forEach { spec ->
            ModelCard(
                spec = spec,
                st = states[spec.id] ?: ModelState.NotInstalled,
                partial = vm.models.partialBytes(spec),
                note = s.loadNotes[spec.id.substringBefore('-')],
                onDownload = { startDownload(spec) },
                onCancel = { vm.cancelDownload(spec) },
                onDelete = { vm.deleteModel(spec) },
            )
        }

        SmokeTestPanel(state = s, onRun = vm::runSmokeTest)

        Text("2. Hearing test", style = MaterialTheme.typography.titleMedium)
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Tap, say a sentence, then stop talking. Alfred ends the turn himself when you pause.")
                Button(onClick = onListen) { Text(if (s.listening) "Stop" else "Start listening") }
                if (s.listening) {
                    Text(if (s.speechDetected) "Speech detected" else "Waiting for speech...")
                    if (s.partial.isNotEmpty()) Text(s.partial, style = MaterialTheme.typography.bodyLarge)
                }
                if (s.finalText.isNotEmpty()) {
                    Text("Heard: ${s.finalText}", style = MaterialTheme.typography.bodyLarge)
                    Text(s.asrNote, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Text("3. Choose Alfred's voice", style = MaterialTheme.typography.titleMedium)
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = s.ttsText,
                    onValueChange = vm::setTtsText,
                    label = { Text("What should he say?") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Speed %.2fx".format(s.speed), style = MaterialTheme.typography.labelMedium)
                Slider(value = s.speed, onValueChange = vm::setSpeed, valueRange = 0.8f..1.2f)
                BRITISH_VOICES.forEach { v ->
                    val result = s.ttsResults[v.sid]
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioButton(selected = s.voiceSid == v.sid, onClick = { vm.selectVoice(v.sid) })
                        Column(Modifier.weight(1f)) {
                            Text(v.name, style = MaterialTheme.typography.bodyLarge)
                            if (result != null) {
                                Text(
                                    "first sound %d ms, %.2fx real time".format(result.firstAudioMs, result.realTimeFactor),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        FilledTonalButton(
                            onClick = { vm.playVoice(v.sid) },
                            enabled = s.playingSid == null || s.playingSid == v.sid,
                        ) { Text(if (s.playingSid == v.sid) "Stop" else "Play") }
                    }
                }
                Text("The selected voice is saved for Alfred.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Text("4. Report", style = MaterialTheme.typography.titleMedium)
        Text(
            "Copies speeds, memory use and load times so you can paste them into the chat.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = { clipboard.setText(AnnotatedString(vm.report())) }) { Text("Copy report") }
    }
}

@Composable
private fun ModelCard(
    spec: ModelSpec,
    st: ModelState,
    partial: Long,
    note: String?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(spec.title, style = MaterialTheme.typography.titleSmall)
            Text(spec.purpose, style = MaterialTheme.typography.bodySmall)
            when (st) {
                is ModelState.NotInstalled -> {
                    Text(
                        "Not downloaded. ${mb(spec.downloadBytes)} to download" +
                            if (partial > 0) " (a partial download is kept and will resume)" else "",
                    )
                    Button(onClick = onDownload) { Text(if (partial > 0) "Resume download" else "Download") }
                }
                is ModelState.Downloading -> {
                    val fraction = if (st.totalBytes > 0) (st.doneBytes.toFloat() / st.totalBytes).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text("${mb(st.doneBytes)} of ${mb(st.totalBytes)}")
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
                is ModelState.Verifying -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Checking the download...")
                }
                is ModelState.Extracting -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text("Unpacking...")
                }
                is ModelState.Installed -> {
                    Text("Ready. ${mb(st.sizeBytes)} on this phone.")
                    if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
                is ModelState.Failed -> {
                    Text(st.message, color = MaterialTheme.colorScheme.error)
                    Button(onClick = onDownload) { Text("Try again") }
                }
            }
        }
    }
}
