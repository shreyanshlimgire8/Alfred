package com.alfred.app.voice

import android.content.Context
import android.net.ConnectivityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.alfred.app.Manor
import com.alfred.app.Serif

private fun mb(bytes: Long) = "%.0f MB".format(bytes / 1_048_576.0)

/** Alfred's voice (Lewis), its speed, and the voice files it needs. */
@Composable
fun VoiceLabScreen(onBack: () -> Unit, vm: VoiceLabViewModel = viewModel()) {
    BackHandler(onBack = onBack)
    val s = vm.state
    val states by vm.models.states.collectAsState()
    val context = LocalContext.current
    val lewis = BRITISH_VOICES.firstOrNull { it.name == "Lewis" }
    LaunchedEffect(Unit) { lewis?.let { vm.selectVoice(it.sid) } }
    val metered = (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    Column(
        Modifier.fillMaxSize().background(Manor.Night).systemBarsPadding().verticalScroll(rememberScrollState())
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("\u2190  Back", color = Manor.Gold, fontSize = 15.sp, modifier = Modifier.clickable(onClick = onBack))
        Text("Voice", fontFamily = Serif, fontSize = 34.sp, color = Manor.Ivory)
        s.error?.let { Text(it, color = Manor.Danger, fontSize = 13.sp) }

        Card {
            Text("Lewis", color = Manor.Ivory, fontSize = 18.sp)
            Text("Speed %.2fx".format(s.speed), color = Manor.Muted, fontSize = 13.sp)
            Slider(value = s.speed, onValueChange = vm::setSpeed, valueRange = 0.8f..1.2f)
            if (lewis != null) {
                Pill(if (s.playingSid == lewis.sid) "Stop" else "Hear him") { vm.playVoice(lewis.sid) }
            }
        }

        Text("Voice files", color = Manor.Muted, fontSize = 13.sp)
        VoiceModels.all.forEach { spec ->
            val st = states[spec.id] ?: ModelState.NotInstalled
            Card {
                Text(spec.title, color = Manor.Ivory, fontSize = 15.sp)
                when (st) {
                    is ModelState.Installed -> Text("Ready \u00B7 ${mb(st.sizeBytes)}", color = Manor.Muted, fontSize = 13.sp)
                    is ModelState.Downloading -> {
                        Text("${mb(st.doneBytes)} of ${mb(st.totalBytes)}", color = Manor.Muted, fontSize = 13.sp)
                        Pill("Cancel") { vm.cancelDownload(spec) }
                    }
                    is ModelState.Verifying -> Text("Checking\u2026", color = Manor.Muted, fontSize = 13.sp)
                    is ModelState.Extracting -> Text("Unpacking\u2026", color = Manor.Muted, fontSize = 13.sp)
                    is ModelState.Failed -> {
                        Text(st.message, color = Manor.Danger, fontSize = 13.sp)
                        Pill("Try again") { vm.download(spec) }
                    }
                    is ModelState.NotInstalled -> Pill(
                        "Download ${mb(spec.downloadBytes)}" + if (metered) " on mobile data" else "",
                    ) { vm.download(spec) }
                }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Manor.Panel).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun Pill(label: String, onClick: () -> Unit) {
    Text(
        label, color = Manor.Night, fontSize = 14.sp,
        modifier = Modifier.clip(CircleShape).background(Manor.Gold).clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
    )
}
