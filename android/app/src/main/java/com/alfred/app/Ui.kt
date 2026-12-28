package com.alfred.app

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.alfred.app.voice.VoiceLabScreen

@Composable
fun AlfredApp(vm: AlfredViewModel = viewModel()) {
    var voiceLabOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { ClientHints.init(ctx) }
    AlfredTheme {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Manor.Night)) {
                when {
                    vm.state.booting -> BootScreen()
                    vm.state.server == null -> SetupScreen(vm)
                    vm.state.session == null -> AuthScreen(vm)
                    voiceLabOpen -> VoiceLabScreen(onBack = { voiceLabOpen = false })
                    settingsOpen -> SettingsScreen(
                        vm,
                        onBack = { settingsOpen = false },
                        onOpenVoiceLab = { voiceLabOpen = true },
                    )
                    else -> ChatScreen(
                        vm,
                        onOpenVoiceLab = { voiceLabOpen = true },
                        onOpenSettings = { settingsOpen = true },
                    )
                }
            }
        }
    }
}

private fun hostOf(url: String?): String = url?.let { Uri.parse(it).host } ?: ""

@Composable
private fun Masthead(tagline: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Monogram(76.dp)
        Spacer(Modifier.height(16.dp))
        Text("Alfred", style = TextStyle(brush = AccentBrush, fontSize = 36.sp, fontWeight = FontWeight.Light))
        Spacer(Modifier.height(4.dp))
        Text(tagline, color = Manor.Muted, fontSize = 15.sp)
    }
}

@Composable
fun BootScreen() {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Masthead("")
    }
}

@Composable
fun SetupScreen(vm: AlfredViewModel) {
    val s = vm.state
    var url by rememberSaveable { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
    ) {
        Masthead("Connect to your own server")
        Spacer(Modifier.height(24.dp))
        Text(
            "Alfred runs on your own free backend and Supabase project, so your chats stay in your accounts. " +
                "Set it up first (see the guide in the GitHub repository), then enter the backend address.",
            style = MaterialTheme.typography.bodyMedium,
            color = Manor.IvorySoft,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Backend address") },
            placeholder = { Text("https://my-alfred.vercel.app") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        s.setupMessage?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { vm.connect(url) },
            enabled = url.isNotBlank() && !s.setupBusy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (s.setupBusy) "Connecting..." else "Connect") }
    }
}

@Composable
fun AuthScreen(vm: AlfredViewModel) {
    val s = vm.state
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    val ready = !s.authBusy && email.isNotBlank() && password.length >= 6

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
    ) {
        Masthead("At your service")
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password (6+ characters)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        s.authMessage?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = { vm.signIn(email, password) }, enabled = ready, modifier = Modifier.fillMaxWidth()) {
            Text(if (s.authBusy) "Please wait..." else "Sign in")
        }
        TextButton(onClick = { vm.signUp(email, password) }, enabled = ready, modifier = Modifier.fillMaxWidth()) {
            Text("Create account")
        }
        Spacer(Modifier.height(16.dp))
        Text("Server: ${hostOf(s.server?.backendUrl)}", style = MaterialTheme.typography.bodySmall, color = Manor.Muted)
        TextButton(onClick = { vm.changeServer() }) { Text("Change server") }
    }
}

@Composable
fun BotSettingsDialog(profile: BotProfile, onSave: (BotProfile) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(profile.botName) }
    var instructions by remember { mutableStateOf(profile.instructions) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Customise your assistant") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("Assistant name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = instructions,
                    onValueChange = { instructions = it.take(2000) },
                    label = { Text("What Alfred should know about you and how to behave") },
                    placeholder = { Text("e.g. My best friend is Raj. Keep answers short.") },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(BotProfile(name.trim(), instructions.trim())) },
                enabled = name.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
