package com.alfred.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Shows the phone setup once, the first time the chat opens. */
@Composable
fun FirstRun() {
    val context = LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences("alfred_ui", Context.MODE_PRIVATE) }
    var open by rememberSaveable { mutableStateOf(!prefs.getBoolean("set_up", false)) }
    if (open) {
        PhoneSetup {
            open = false
            prefs.edit().putBoolean("set_up", true).apply()
        }
    }
}

/** Every permission Alfred can use, on one screen. All are optional. */
@Composable
fun PhoneSetup(onClose: () -> Unit) {
    val context = LocalContext.current
    var round by remember { mutableStateOf(0) }
    val wanted = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.READ_CALENDAR)
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { round++ }
    val basic = round >= 0 && wanted.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    fun open(action: String, mine: Boolean = false) {
        runCatching {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (mine) intent.data = Uri.parse("package:" + context.packageName)
            context.startActivity(intent)
        }
    }
    fun listed(setting: String) =
        Settings.Secure.getString(context.contentResolver, setting).orEmpty().contains(context.packageName)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Manor.Night).safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Set up your phone", fontFamily = Serif, fontSize = 30.sp, color = Manor.Ivory)
            Text("Tap each one you want. Skip any you don't; Alfred works without them.", color = Manor.Muted, fontSize = 14.sp)
            KeyFields()
            Step("Microphone, calendar, contacts, location, notifications", "To hear you and know your day", basic) {
                ask.launch(wanted.toTypedArray())
            }
            Step("Control the phone", "Accessibility: do tasks in apps and read open chats", listed("enabled_accessibility_services")) {
                open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            }
            Step("Read notifications", "To tell you what you missed", listed("enabled_notification_listeners")) {
                open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
            Step("Show over other apps", "For the floating status", Settings.canDrawOverlays(context)) {
                open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, mine = true)
            }
            if (Build.VERSION.SDK_INT >= 30) {
                Step("All files", "To use WhatsApp's photos without copying them", Environment.isExternalStorageManager()) {
                    open(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, mine = true)
                }
            }
            Text(
                "If a switch is greyed out, open the app's info page, tap the three dots and allow restricted settings.",
                color = Manor.Muted, fontSize = 12.sp,
            )
            Text(
                "Open app info", color = Manor.Gold, fontSize = 14.sp,
                modifier = Modifier.clickable { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, mine = true) }.padding(8.dp),
            )
            Text("Done", color = Manor.Gold, fontSize = 18.sp, modifier = Modifier.clickable(onClick = onClose).padding(12.dp))
        }
    }
}

@Composable
private fun Step(title: String, why: String, done: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Manor.Panel).clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        Text((if (done) "\u2713  " else "") + title, color = if (done) Manor.Gold else Manor.Ivory, fontSize = 15.sp)
        Text(why, color = Manor.Muted, fontSize = 13.sp)
    }
}
