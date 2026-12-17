package com.alfred.app.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Download, phrase and on/off switch for the "Hey Alfred" wake word. */
@Composable
fun WakeWordPanel(vm: VoiceLabViewModel) {
    val ctx = LocalContext.current
    val settings = remember { WakeSettings(ctx) }
    val spec = WakeModels.KWS
    val states by vm.models.states.collectAsState()
    val installed = vm.models.isInstalled(spec)
    val st = states[spec.id]

    var enabled by remember { mutableStateOf(settings.enabled && installed) }
    var phrase by remember { mutableStateOf(settings.phrase) }
    var savedPhrase by remember { mutableStateOf(settings.phrase) }
    var message by remember { mutableStateOf<String?>(null) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            settings.enabled = true
            enabled = true
            message = null
            WakeWordService.start(ctx)
        } else {
            enabled = false
            message = "The microphone permission is needed to listen for the wake word."
        }
    }

    fun turnOn() {
        val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        permissions.launch(wanted.toTypedArray())
    }

    fun turnOff() {
        settings.enabled = false
        enabled = false
        WakeWordService.stop(ctx)
    }

    Text("Wake word", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Say the phrase and Alfred beeps and shows a Tap to talk notification (it also tries to open " +
                    "itself, which Android only allows sometimes). While Alfred is open the wake word waits and " +
                    "you use the Mic button. Stop it any time from the notification.",
                style = MaterialTheme.typography.bodySmall,
            )
            when {
                !installed && st is ModelState.Downloading -> {
                    val fraction = if (st.totalBytes > 0) (st.doneBytes.toFloat() / st.totalBytes).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text("Downloading the wake word model...", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.cancelDownload(spec) }) { Text("Cancel") }
                }
                !installed && (st is ModelState.Verifying || st is ModelState.Extracting) ->
                    Text("Preparing the wake word model...", style = MaterialTheme.typography.bodySmall)
                !installed -> {
                    if (st is ModelState.Failed) Text(st.message, color = MaterialTheme.colorScheme.error)
                    Text("The wake word model is a 17 MB download.", style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { vm.download(spec) }) { Text("Download") }
                }
                else -> {
                    OutlinedTextField(
                        value = phrase,
                        onValueChange = { phrase = it.take(40) },
                        label = { Text("Wake phrase") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val cleaned = WakePhrase.clean(phrase)
                    if (cleaned != savedPhrase) {
                        TextButton(
                            onClick = {
                                if (WakePhrase.isValid(cleaned)) {
                                    settings.phrase = cleaned
                                    savedPhrase = cleaned
                                    phrase = cleaned
                                    message = null
                                    if (enabled) {
                                        WakeWordService.stop(ctx)
                                        WakeWordService.start(ctx)
                                    }
                                } else {
                                    message = "Use one to four words made of letters only."
                                }
                            },
                        ) { Text("Save phrase") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Switch(checked = enabled, onCheckedChange = { if (it) turnOn() else turnOff() })
                        Text(if (enabled) "Listening in the background" else "Off")
                    }
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
