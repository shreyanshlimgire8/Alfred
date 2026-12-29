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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.alfred.app.access.DefaultAssistantSection
import com.alfred.app.access.PhoneControl
import com.alfred.app.access.PhoneControlSettings
import com.alfred.app.access.TaskLogSection
import com.alfred.app.voice.HandsFree
import kotlinx.coroutines.delay

private class Permission(val title: String, val why: String, val allowed: Boolean, val allow: () -> Unit)

internal val MODELS = listOf(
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
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = TextStyle(brush = AccentBrush, fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFamily = Sans))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Manor.Panel).padding(vertical = 8.dp),
            content = content,
        )
    }
}

@Composable
internal fun Line(title: String, detail: String, end: @Composable () -> Unit) {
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
    var page by rememberSaveable { mutableStateOf("") }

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
                Permission("Phone control", "Lets Alfred tap, type and see the screen", PhoneControl.isOn()) {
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

    BackHandler(enabled = page.isNotEmpty()) { page = "" }
    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        SettingsHeader(if (page.isEmpty()) "Settings" else page) { if (page.isEmpty()) onBack() else page = "" }
        when (page) {
            "" -> SettingsHome(
                email = vm.state.session?.email ?: "",
                missing = permissions.count { !it.allowed },
                open = { page = it },
                voice = onOpenVoiceLab,
                signOut = { vm.signOut() },
            )
            "Permissions" -> Section("ACCESS") {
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
            "Your Alfred" -> Section("BEHAVIOUR") {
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
            }
            "Phone and privacy" -> {
                DefaultAssistantSection()
                Section("LOCATION") {
                    val city = remember(tick) { ClientHints.city }
                    Line("Your area", city.ifEmpty { "Unknown until location is allowed" }) {
                        TextButton(onClick = { ClientHints.refreshLocation(ctx) }) { Text("Refresh") }
                    }
                }
            }
            "Models and memory" -> {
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
                MoreSettings()
            }
            "Task log" -> TaskLogSection()
        }
    }
}

@Composable
private fun SettingsHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconTap(onBack, Modifier.background(Manor.PanelHigh, CircleShape)) { LineIcon(Icons24.BACK) }
        Text(title, fontFamily = Serif, fontSize = 30.sp, color = Manor.Ivory, modifier = Modifier.padding(start = 16.dp))
    }
}

/** The first page: one row for each group. */
@Composable
internal fun SettingsHome(email: String, missing: Int, open: (String) -> Unit, voice: () -> Unit, signOut: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Manor.Panel).padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Monogram(40.dp)
            Column(Modifier.padding(start = 16.dp)) {
                Text("Signed in", color = Manor.Muted, fontSize = 12.sp)
                Text(email, color = Manor.Ivory, fontSize = 15.sp, maxLines = 1)
            }
        }
        Group {
            Entry(Icons24.SPARK, "Your Alfred", "Personality and behaviour") { open("Your Alfred") }
            Entry(Icons24.TALK, "Voice", "Wake word and speech", onClick = voice)
            Entry(Icons24.CHIP, "Models and memory", "What thinks and what is remembered") { open("Models and memory") }
        }
        Group {
            Entry(Icons24.SHIELD, "Permissions", if (missing == 0) "All allowed" else "$missing to allow") { open("Permissions") }
            Entry(Icons24.PHONE, "Phone and privacy", "Calendar, notifications, assistant") { open("Phone and privacy") }
            Entry(Icons24.LIST, "Task log", "What Alfred did on your phone") { open("Task log") }
        }
        Group { Entry(Icons24.OUT, "Sign out", "", Manor.Danger, signOut) }
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Manor.Panel), content = content)
}

@Composable
private fun Entry(icon: String, title: String, detail: String, tint: Color = Manor.Ivory, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, if (tint == Manor.Ivory) Manor.Gold else tint)
        Column(Modifier.weight(1f).padding(start = 18.dp)) {
            Text(title, color = tint, fontSize = 16.sp)
            if (detail.isNotEmpty()) Text(detail, color = Manor.Muted, fontSize = 12.sp)
        }
        LineIcon(Icons24.CHEVRON, Manor.Muted, 16.dp)
    }
}
