package com.alfred.app

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alfred.app.access.PhoneControl
import com.alfred.app.access.PhoneControlSettings
import com.alfred.app.voice.HandsFree
import kotlinx.coroutines.delay

private class Permission(val title: String, val why: String, val allowed: Boolean, val allow: () -> Unit)

private val MODELS = listOf(
    "auto" to "Auto: picks by how hard the request is",
    "fast" to "Fast: quickest replies",
    "deep" to "Deep reasoning: strongest first",
    "gemini-3.5-flash-lite" to "Gemini 3.5 Flash Lite",
    "gemini-3.1-flash-lite" to "Gemini 3.1 Flash Lite",
    "gemini-3.6-flash" to "Gemini 3.6 Flash",
    "gemini-3.5-flash" to "Gemini 3.5 Flash",
    "gemini-3.8-flash" to "Gemini 3.8 Flash",
)

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = TextStyle(brush = AccentBrush, fontSize = 13.sp, fontWeight = FontWeight.Medium))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Manor.Panel).padding(vertical = 8.dp),
            content = content,
        )
    }
}

@Composable
private fun Line(title: String, detail: String, end: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Manor.Ivory, fontSize = 15.sp)
            if (detail.isNotEmpty()) Text(detail, color = Manor.Muted, fontSize = 12.sp)
        }
        end()
    }
}

@Composable
fun SettingsScreen(vm: AlfredViewModel, onBack: () -> Unit, onOpenVoiceLab: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var confirm by remember { mutableStateOf(PhoneControlSettings(ctx).confirmRisky) }
    var handsFree by remember { mutableStateOf(HandsFree.isEnabled(ctx)) }
    var model by remember { mutableStateOf(ClientHints.model) }
    var customising by remember { mutableStateOf(false) }

    // The answers change in Android's own screens, so they are checked again every moment.
    LaunchedEffect(Unit) {
        while (true) {
            delay(800)
            tick++
        }
    }
    BackHandler(onBack = onBack)

    fun open(action: String, forThisApp: Boolean) {
        runCatching {
            val intent = Intent(action)
            if (forThisApp) intent.data = Uri.parse("package:" + ctx.packageName)
            ctx.startActivity(intent)
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // Android stops showing the question after two refusals; the app's settings page still works.
        if (ok) ClientHints.refreshLocation(ctx) else open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
        tick++
    }

    fun runtime(title: String, why: String, name: String) = Permission(
        title, why, ctx.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED,
    ) { launcher.launch(name) }

    val permissions = remember(tick) {
        buildList {
            add(
                Permission("Phone control", "Lets Alfred tap, type and read the screen", PhoneControl.isOn()) {
                    open(Settings.ACTION_ACCESSIBILITY_SETTINGS, false)
                },
            )
            add(
                Permission("Show over other apps", "The listening sheet and working pill", Settings.canDrawOverlays(ctx)) {
                    open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
                },
            )
            add(runtime("Microphone", "Hearing you", Manifest.permission.RECORD_AUDIO))
            add(runtime("Location", "Weather, news and places near you", Manifest.permission.ACCESS_COARSE_LOCATION))
            if (Build.VERSION.SDK_INT >= 33) {
                add(runtime("Notifications", "Task results", Manifest.permission.POST_NOTIFICATIONS))
            }
            add(runtime("Contacts", "Finding people by name", Manifest.permission.READ_CONTACTS))
            add(runtime("Phone calls", "Calling for you", Manifest.permission.CALL_PHONE))
            val exact = Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
            add(
                Permission("Alarms and reminders", "Scheduled tasks", exact) {
                    open(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, true)
                },
            )
            val free = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
            add(
                Permission("Unrestricted battery", "Keeps Alfred running in the background", free) {
                    open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, false)
                },
            )
        }
    }

    if (customising) {
        BotSettingsDialog(
            profile = vm.state.profile,
            onSave = { vm.saveProfile(it); customising = false },
            onDismiss = { customising = false },
        )
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 8.dp))
        }
        Section("PERMISSIONS") {
            permissions.forEach { p ->
                Line(p.title, p.why) {
                    if (p.allowed) {
                        Text("Allowed", color = Color(0xFF5FD6A0), fontSize = 13.sp)
                    } else {
                        TextButton(onClick = p.allow) { Text("Allow") }
                    }
                }
            }
        }
        Section("ASSISTANT") {
            Line("Ask before acting", "Confirm calls, messages and risky steps") {
                Switch(checked = confirm, onCheckedChange = { confirm = it; PhoneControlSettings(ctx).confirmRisky = it })
            }
            Line("Talk after the wake word", "Answer out loud without opening the app") {
                Switch(checked = handsFree, onCheckedChange = { handsFree = it; HandsFree.setEnabled(ctx, it) })
            }
            Line("Speak replies in chat", "") {
                Switch(checked = vm.state.speakReplies, onCheckedChange = { vm.setSpeakReplies(it) })
            }
            Line("About you and personality", "Alfred remembers this in every chat") {
                TextButton(onClick = { customising = true }) { Text("Edit") }
            }
            Line("Wake word and voice", "") {
                TextButton(onClick = onOpenVoiceLab) { Text("Open") }
            }
        }
        Section("AI MODEL") {
            MODELS.forEach { (id, label) ->
                Row(
                    Modifier.fillMaxWidth().clickable { model = id; ClientHints.model = id }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = model == id, onClick = { model = id; ClientHints.model = id })
                    Text(label, color = Manor.Ivory, fontSize = 14.sp)
                }
            }
        }
        Section("USAGE AND LOCATION") {
            val today = remember(tick) { ClientHints.requestsToday() }
            val city = remember(tick) { ClientHints.city }
            Line("AI requests today", "Counted on this phone; Google's remaining quota is not visible to apps") {
                Text("$today", color = Manor.Ivory, fontSize = 18.sp)
            }
            Line("Your area", city.ifEmpty { "Unknown until location is allowed" }) {
                TextButton(onClick = { ClientHints.refreshLocation(ctx) }) { Text("Refresh") }
            }
        }
    }
}
