package com.alfred.app.access

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Shows whether phone control is on, and takes the owner to the Android settings where it is switched on. */
@Composable
fun AccessibilityPanel() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(PhoneControl.isOn()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            on = PhoneControl.isOn()
        }
    }
    Text("Phone control", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Lets Alfred open any app, send WhatsApp messages and do jobs with several steps by reading the " +
                    "screen and tapping, typing and scrolling for you, only when you ask. What is on the screen " +
                    "is sent to your own Alfred server to decide the next step. Password boxes are never read or " +
                    "typed into.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                if (on) "Phone control is ON." else "Phone control is off.",
                style = MaterialTheme.typography.bodyLarge,
            )
            if (!on) {
                Text(
                    "To switch it on: open Accessibility settings, choose Alfred under Installed apps, and turn it " +
                        "on. If Android says the setting is restricted, open Alfred's App info, tap the three dots " +
                        "and choose Allow restricted settings, then try again.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            val settings = remember { PhoneControlSettings(ctx) }
            var confirm by remember { mutableStateOf(settings.confirmRisky) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(
                    checked = confirm,
                    onCheckedChange = {
                        confirm = it
                        settings.confirmRisky = it
                    },
                )
                Text(
                    if (confirm) "Alfred asks Yes or No before calls, texts and risky steps"
                    else "Alfred does calls, texts and risky steps without asking",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) {
                Text("Open Accessibility settings")
            }
            TextButton(
                onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            ) { Text("Open Alfred's App info") }
        }
    }
}
