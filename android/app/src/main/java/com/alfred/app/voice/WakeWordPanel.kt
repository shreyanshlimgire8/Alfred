package com.alfred.app.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private const val TEACH_ROUNDS = 5

/** Download, phrase, voice learning, sensitivity, on/off switch, live status and a test for the wake word. */
@Composable
fun WakeWordPanel(vm: VoiceLabViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { WakeSettings(ctx) }
    val tuning = remember { WakeTuning(ctx) }
    val spec = WakeModels.KWS
    val states by vm.models.states.collectAsState()
    val installed = vm.models.isInstalled(spec)
    val st = states[spec.id]

    var enabled by remember { mutableStateOf(settings.enabled && installed) }
    var phrase by remember { mutableStateOf(settings.phrase) }
    var savedPhrase by remember { mutableStateOf(settings.phrase) }
    var sensitivity by remember { mutableStateOf(tuning.sensitivity) }
    var message by remember { mutableStateOf<String?>(null) }

    var testing by remember { mutableStateOf(false) }
    var testLevel by remember { mutableStateOf(0f) }
    var testHeard by remember { mutableStateOf(0) }
    var testResult by remember { mutableStateOf<String?>(null) }

    var teaching by remember { mutableStateOf(false) }
    var teachNote by remember { mutableStateOf<String?>(null) }
    var learnedCount by remember { mutableStateOf(if (installed) WakeLearned.read(ctx).size else 0) }

    // Refresh the live status once a second while this screen is open.
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }
    val live = remember(tick) { WakeStatus.snapshot() }
    val notificationsOn = remember(tick) { NotificationManagerCompat.from(ctx).areNotificationsEnabled() }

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

    fun restartIfOn() {
        if (!enabled) return
        WakeWordService.stop(ctx)
        WakeWordService.start(ctx)
    }

    fun micAllowed() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    Text("Wake word", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Say the phrase and Alfred beeps and shows a Tap to talk notification (it also tries to open " +
                    "itself, which Android only allows sometimes). While Alfred is open the wake word waits and " +
                    "you use the Mic button. It pauses by itself when battery saver is on or the battery is under " +
                    "15%. Stop it any time from the notification.",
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
                                    restartIfOn()
                                } else {
                                    message = "Use one to four words made of letters only."
                                }
                            },
                        ) { Text("Save phrase") }
                    }

                    // Teach the model how it hears this voice: the most effective way to make it reliable.
                    Text("Teach Alfred your voice", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Say the phrase $TEACH_ROUNDS times, one recording each, the way you normally would. Alfred " +
                            "learns how the model hears you and uses that. Learned so far: $learnedCount.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !teaching && !testing,
                            onClick = {
                                if (!micAllowed()) {
                                    message = "Switch the wake word on once to allow the microphone, then teach."
                                } else {
                                    message = null
                                    teaching = true
                                    testLevel = 0f
                                    scope.launch {
                                        val learned = ArrayList<String>()
                                        try {
                                            for (round in 1..TEACH_ROUNDS) {
                                                teachNote = "Round $round of $TEACH_ROUNDS: get ready..."
                                                delay(900)
                                                teachNote = "Round $round of $TEACH_ROUNDS: say \"${settings.phrase}\" now"
                                                val pieces = WakeEnroller(ctx).listen(2.6f) { testLevel = it }
                                                val heardAs = WakeEnroller.readable(pieces)
                                                if (pieces.size in 3..14) learned.add(pieces.joinToString(" "))
                                                teachNote = "Round $round heard: " + heardAs.ifBlank { "(nothing clear)" }
                                                delay(1100)
                                            }
                                            if (learned.isEmpty()) {
                                                teachNote = "I could not hear clear speech. Try again closer to the microphone."
                                            } else {
                                                WakeLearned.save(ctx, learned)
                                                learnedCount = WakeLearned.read(ctx).size
                                                teachNote = "Learned ${learned.distinct().size} way(s) you say it. Now try the test below."
                                                restartIfOn()
                                            }
                                        } catch (e: Exception) {
                                            teachNote = "Teaching failed: ${e.message ?: e.javaClass.simpleName}"
                                        }
                                        teaching = false
                                        testLevel = 0f
                                    }
                                }
                            },
                        ) { Text(if (teaching) "Teaching..." else "Teach my voice") }
                        if (learnedCount > 0) {
                            TextButton(
                                enabled = !teaching,
                                onClick = {
                                    WakeLearned.clear(ctx)
                                    learnedCount = 0
                                    teachNote = "Forgot the learned voice."
                                    restartIfOn()
                                },
                            ) { Text("Forget my voice") }
                        }
                    }
                    if (teaching) {
                        LinearProgressIndicator(progress = { (testLevel * 4f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                    teachNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                    Text(
                        "Sensitivity: ${(sensitivity * 100).toInt()}%  (higher hears you more easily but may " +
                            "trigger by mistake)",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Slider(
                        value = sensitivity,
                        onValueChange = {
                            sensitivity = it
                            tuning.sensitivity = it
                        },
                        onValueChangeFinished = { restartIfOn() },
                    )

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Switch(checked = enabled, onCheckedChange = { if (it) turnOn() else turnOff() })
                        Text(if (enabled) "Listening in the background" else "Off")
                    }

                    // Live status: shows whether the background listener is really running and what it hears.
                    Text(
                        if (live.running) "Background listener: ${live.state}" else "Background listener: not running",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (enabled && !live.running) {
                        Text(
                            "The switch is on but the listener is not running. Android may have stopped it. " +
                                "Switch it off and on again, and use Keep running in the background below.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (live.running) {
                        Text(
                            "Processor use: about %.1f%% of one core. Heard the phrase %d time(s)%s.".format(
                                live.cpuPercent,
                                live.heardCount,
                                if (live.lastHeardAt > 0) {
                                    ", last at " + DateFormat.getTimeInstance().format(Date(live.lastHeardAt))
                                } else {
                                    ""
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    live.problem?.let {
                        Text("Problem: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!notificationsOn) {
                        Text(
                            "Notifications are turned off for Alfred, so you will not see Tap to talk.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(
                            onClick = {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
                                    )
                                }
                            },
                        ) { Text("Open notification settings") }
                    }
                    TextButton(
                        onClick = {
                            runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                        },
                    ) { Text("Keep running in the background") }

                    // A test inside Alfred: checks that the phrase is heard, separately from the background listener.
                    Button(
                        enabled = !testing && !teaching,
                        onClick = {
                            if (!micAllowed()) {
                                message = "Switch the wake word on once to allow the microphone, then test."
                            } else {
                                message = null
                                testing = true
                                testHeard = 0
                                testResult = null
                                scope.launch {
                                    testResult = try {
                                        WakeTest(ctx).run(20, { testLevel = it }, { testHeard = it })
                                    } catch (e: Exception) {
                                        "The test failed: ${e.message ?: e.javaClass.simpleName}"
                                    }
                                    testing = false
                                    testLevel = 0f
                                }
                            }
                        },
                    ) { Text(if (testing) "Listening for 20 seconds. Say the phrase" else "Test the wake word now") }
                    if (testing) {
                        LinearProgressIndicator(progress = { (testLevel * 4f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        Text("Heard the phrase: $testHeard", style = MaterialTheme.typography.bodySmall)
                    }
                    testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
