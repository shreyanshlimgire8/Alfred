package com.alfred.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.alfred.app.voice.VoiceLabScreen
import kotlinx.coroutines.launch

@Composable
fun AlfredTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(context)
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun AlfredApp(vm: AlfredViewModel = viewModel()) {
    var voiceLabOpen by rememberSaveable { mutableStateOf(false) }
    AlfredTheme {
        Surface(Modifier.fillMaxSize()) {
            when {
                vm.state.booting -> BootScreen()
                vm.state.server == null -> SetupScreen(vm)
                vm.state.session == null -> AuthScreen(vm)
                voiceLabOpen -> VoiceLabScreen(onBack = { voiceLabOpen = false })
                else -> ChatScreen(vm, onOpenVoiceLab = { voiceLabOpen = true })
            }
        }
    }
}

private fun hostOf(url: String?): String = url?.let { Uri.parse(it).host } ?: ""

@Composable
fun BootScreen() {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Alfred", style = MaterialTheme.typography.displaySmall)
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
        Text("Alfred", style = MaterialTheme.typography.displaySmall)
        Text("Connect to your own server", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(16.dp))
        Text(
            "Alfred runs on your own free backend and Supabase project, so your chats stay in your accounts. " +
                "Set it up first (see the guide in the GitHub repository), then enter the backend address.",
            style = MaterialTheme.typography.bodyMedium,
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
        Text("Alfred", style = MaterialTheme.typography.displaySmall)
        Text("Your personal assistant", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(24.dp))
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
        Text("Server: ${hostOf(s.server?.backendUrl)}", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { vm.changeServer() }) { Text("Change server") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: AlfredViewModel, onOpenVoiceLab: () -> Unit) {
    val s = vm.state
    val ctx = LocalContext.current
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var showSettings by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ConversationSummary?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationSummary?>(null) }
    var confirmDeleteAll by remember { mutableStateOf(false) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.toggleMic() else vm.onMicDenied()
    }
    val onMic: () -> Unit = {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            vm.toggleMic()
        } else {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Alfred asks for contacts / call permission the first time an action needs it.
    val actionPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.onPermissionsResult()
    }
    LaunchedEffect(s.pendingPermissions) {
        if (s.pendingPermissions.isNotEmpty()) actionPermissionLauncher.launch(s.pendingPermissions.toTypedArray())
    }

    // The list is reversed (newest at the bottom, growing upward), so it stays pinned while streaming.
    LaunchedEffect(s.messages.size) { listState.scrollToItem(0) }

    if (showSettings) {
        BotSettingsDialog(
            profile = s.profile,
            onSave = { vm.saveProfile(it); showSettings = false },
            onDismiss = { showSettings = false },
        )
    }
    renameTarget?.let { c ->
        RenameDialog(
            initial = c.title,
            onConfirm = { vm.renameConversation(c.id, it); renameTarget = null },
            onDismiss = { renameTarget = null },
        )
    }
    deleteTarget?.let { c ->
        ConfirmDeleteDialog(
            title = "Delete this chat?",
            message = "\"${c.title}\" and all of its messages will be permanently deleted from the database. This can't be undone.",
            onConfirm = { vm.deleteConversation(c.id); deleteTarget = null },
            onDismiss = { deleteTarget = null },
        )
    }
    if (confirmDeleteAll) {
        ConfirmDeleteDialog(
            title = "Delete all chats?",
            message = "Every chat, message and logged action in your account will be permanently deleted from the database. This can't be undone.",
            onConfirm = { vm.deleteAllConversations(); confirmDeleteAll = false; scope.launch { drawer.close() } },
            onDismiss = { confirmDeleteAll = false },
        )
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Column(Modifier.padding(16.dp)) {
                    Text(s.profile.botName, style = MaterialTheme.typography.titleLarge)
                    Text(s.session?.email ?: "", style = MaterialTheme.typography.bodySmall)
                    Text(hostOf(s.server?.backendUrl), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { showSettings = true; scope.launch { drawer.close() } }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Customise assistant")
                }
                TextButton(onClick = { scope.launch { drawer.close() }; onOpenVoiceLab() }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Voice Lab (beta)")
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Speak replies")
                    Switch(checked = s.speakReplies, onCheckedChange = { vm.setSpeakReplies(it) })
                }
                Text("Chats", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(16.dp, 8.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    s.conversations.forEach { c ->
                        key(c.id) {
                            ConversationRow(
                                conversation = c,
                                selected = c.id == s.activeId,
                                onOpen = { vm.openConversation(c.id); scope.launch { drawer.close() } },
                                onRename = { renameTarget = c },
                                onDelete = { deleteTarget = c },
                            )
                        }
                    }
                }
                if (s.conversations.isNotEmpty()) {
                    TextButton(onClick = { confirmDeleteAll = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text("Delete all chats", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = { vm.signOut() }, modifier = Modifier.padding(8.dp)) { Text("Sign out") }
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(s.title, maxLines = 1) },
                    navigationIcon = { TextButton(onClick = { scope.launch { drawer.open() } }) { Text("Menu") } },
                    actions = { TextButton(onClick = { vm.newChat() }) { Text("New") } },
                )
            },
        ) { inner ->
            Column(Modifier.padding(inner).fillMaxSize().imePadding()) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    state = listState,
                    reverseLayout = true,
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(s.messages.asReversed()) { m -> Bubble(m, s.actionNotes) }
                    if (s.messages.isEmpty()) {
                        item { Text("Say hello to ${s.profile.botName}.", style = MaterialTheme.typography.bodyLarge) }
                    }
                }
                s.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp))
                }
                InputBar(
                    botName = s.profile.botName,
                    sending = s.sending,
                    listening = s.listening,
                    partial = s.partial,
                    onSend = { vm.send(it) },
                    onMic = onMic,
                )
            }
        }
    }
}

@Composable
fun Bubble(m: ChatMessage, notes: Map<String, String>) {
    val mine = m.role == "user"
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (m.content.isNotEmpty() || m.actions.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.widthIn(max = 320.dp),
            ) {
                Text(if (m.content.isEmpty()) "..." else m.content, Modifier.padding(12.dp))
            }
        }
        m.actions.forEach { a -> ActionChip(a, notes[a.id]) }
    }
}

/** What Alfred did on the phone, and whether it worked. Actions run without asking. */
@Composable
fun ActionChip(a: ActionItem, note: String?) {
    val failed = a.status == "failed"
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.widthIn(max = 320.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(a.summary, style = MaterialTheme.typography.bodyMedium)
            val status = when (a.status) {
                "running" -> "Working..."
                "done", "approved" -> "Done"
                "failed" -> note ?: "Failed"
                "rejected" -> "Dismissed"
                else -> "Not run"
            }
            Text(
                status,
                style = MaterialTheme.typography.labelMedium,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
fun InputBar(
    botName: String,
    sending: Boolean,
    listening: Boolean,
    partial: String,
    onSend: (String) -> Unit,
    onMic: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    Row(
        Modifier.fillMaxWidth().padding(8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = if (listening && partial.isNotEmpty()) partial else text,
            onValueChange = { text = it },
            enabled = !listening,
            modifier = Modifier.weight(1f),
            placeholder = { Text(if (listening) "Listening..." else "Message $botName") },
            maxLines = 5,
        )
        FilledTonalButton(onClick = onMic, enabled = !sending) { Text(if (listening) "Stop" else "Mic") }
        Button(onClick = { onSend(text); text = "" }, enabled = text.isNotBlank() && !sending && !listening) {
            Text("Send")
        }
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
                    label = { Text("Personality and instructions") },
                    placeholder = { Text("e.g. Speak casually, keep answers short") },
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
