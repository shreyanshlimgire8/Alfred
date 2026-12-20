package com.alfred.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.alfred.app.voice.VoiceLabScreen
import kotlinx.coroutines.launch
import java.time.LocalTime
import kotlin.math.abs

@Composable
fun AlfredApp(vm: AlfredViewModel = viewModel()) {
    var voiceLabOpen by rememberSaveable { mutableStateOf(false) }
    AlfredTheme {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF15181E), Manor.Night)))) {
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
}

private fun hostOf(url: String?): String = url?.let { Uri.parse(it).host } ?: ""

/** The name, a rule and a line of welcome, at the top of the sign-in screens. */
@Composable
private fun Masthead(tagline: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Monogram(76.dp)
        Spacer(Modifier.height(14.dp))
        Text("ALFRED", style = MaterialTheme.typography.displaySmall, color = Manor.Gold)
        Spacer(Modifier.height(4.dp))
        Text(tagline, color = Manor.Muted, fontFamily = FontFamily.Serif, fontSize = 15.sp)
    }
}

@Composable
fun BootScreen() {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Monogram(88.dp)
        Spacer(Modifier.height(16.dp))
        Text("ALFRED", style = MaterialTheme.typography.displaySmall, color = Manor.Gold)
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

private fun greeting(): String {
    val hour = LocalTime.now().hour
    return when {
        hour < 5 -> "Good evening"
        hour < 12 -> "Good morning"
        hour < 17 -> "Good afternoon"
        else -> "Good evening"
    }
}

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
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Monogram(44.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(s.profile.botName, style = MaterialTheme.typography.titleLarge, color = Manor.Gold)
                        Text(s.session?.email ?: "", style = MaterialTheme.typography.bodySmall, color = Manor.Muted)
                        Text(hostOf(s.server?.backendUrl), style = MaterialTheme.typography.bodySmall, color = Manor.Muted)
                    }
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
                Text(
                    "CHATS", style = MaterialTheme.typography.labelMedium, color = Manor.Gold,
                    modifier = Modifier.padding(16.dp, 14.dp, 16.dp, 4.dp),
                )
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
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            ChatHeader(
                name = s.profile.botName,
                status = when {
                    s.listening -> "Listening..."
                    s.sending -> "Thinking..."
                    s.title != "New chat" -> s.title
                    else -> "At your service"
                },
                busy = s.listening || s.sending,
                onMenu = { scope.launch { drawer.open() } },
                onNew = { vm.newChat() },
            )
            if (s.messages.isEmpty()) {
                EmptyChat(
                    name = s.profile.botName,
                    onPick = { vm.send(it) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    state = listState,
                    reverseLayout = true,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(s.messages.asReversed()) { m -> Bubble(m, s.actionNotes) }
                }
            }
            s.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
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

@Composable
private fun ChatHeader(name: String, status: String, busy: Boolean, onMenu: () -> Unit, onNew: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTap(onMenu) { MenuIcon(Manor.Ivory) }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(
                    name.uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    color = Manor.Gold,
                    letterSpacing = 3.sp,
                    maxLines = 1,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy) {
                        PulseDot()
                        Spacer(Modifier.size(6.dp))
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall, color = Manor.Muted, maxLines = 1)
                }
            }
            IconTap(onNew) { PlusIcon(Manor.Gold) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Manor.Hairline))
    }
}

@Composable
private fun PulseDot() {
    val t = rememberInfiniteTransition(label = "pulse")
    val a by t.animateFloat(
        initialValue = 0.3f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse),
        label = "alpha",
    )
    Box(Modifier.size(7.dp).clip(CircleShape).background(Manor.Gold.copy(alpha = a)))
}

@Composable
private fun EmptyChat(name: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Monogram(72.dp)
        Spacer(Modifier.height(18.dp))
        Text("${greeting()}.", style = MaterialTheme.typography.headlineSmall, color = Manor.Ivory)
        Text(
            "How may I be of service?",
            style = MaterialTheme.typography.headlineSmall,
            color = Manor.Gold,
        )
        Spacer(Modifier.height(6.dp))
        Text("$name is listening.", style = MaterialTheme.typography.bodySmall, color = Manor.Muted)
        Spacer(Modifier.height(24.dp))
        listOf(
            "What's the news today?",
            "Set a timer for 10 minutes",
            "Wake me at 6:30 tomorrow",
            "Navigate to the nearest pharmacy",
        ).forEach { suggestion ->
            val shape = RoundedCornerShape(18.dp)
            Box(
                Modifier.padding(vertical = 4.dp).clip(shape).border(1.dp, Manor.Hairline, shape).clickable { onPick(suggestion) },
            ) {
                Text(suggestion, color = Manor.IvorySoft, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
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
            val shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (mine) 18.dp else 4.dp,
                bottomEnd = if (mine) 4.dp else 18.dp,
            )
            Surface(
                shape = shape,
                color = if (mine) Manor.GoldDeep else Manor.Panel,
                border = BorderStroke(1.dp, if (mine) Manor.Gold.copy(alpha = 0.45f) else Manor.Hairline),
                modifier = Modifier.widthIn(max = 330.dp),
            ) {
                if (m.content.isEmpty()) {
                    TypingDots(Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
                } else {
                    val shown = remember(m.content) { markdownText(m.content, Manor.Gold, Manor.PanelHigh) }
                    Text(
                        shown,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        color = Manor.Ivory,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
        m.actions.forEach { a -> ActionChip(a, notes[a.id]) }
    }
}

@Composable
private fun TypingDots(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "dots")
    val p by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { i ->
            val a = 0.25f + 0.75f * (1f - abs(((p + i * 0.2f) % 1f) * 2f - 1f))
            Box(Modifier.size(7.dp).clip(CircleShape).background(Manor.Gold.copy(alpha = a)))
        }
    }
}

/** What Alfred did on the phone, and whether it worked. Actions run without asking. */
@Composable
fun ActionChip(a: ActionItem, note: String?) {
    val failed = a.status == "failed"
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Manor.PanelHigh,
        border = BorderStroke(1.dp, (if (failed) Manor.Danger else Manor.Gold).copy(alpha = 0.4f)),
        modifier = Modifier.widthIn(max = 330.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(a.summary, style = MaterialTheme.typography.bodyMedium, color = Manor.Ivory)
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
                color = if (failed) MaterialTheme.colorScheme.error else Manor.Gold,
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
    val canSend = text.isNotBlank() && !sending && !listening
    val pill = RoundedCornerShape(26.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.weight(1f).clip(pill).background(Manor.Panel)
                .border(1.dp, if (listening) Manor.Gold else Manor.Hairline, pill),
        ) {
            TextField(
                value = if (listening && partial.isNotEmpty()) partial else text,
                onValueChange = { text = it },
                enabled = !listening,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(if (listening) "Listening..." else "Message $botName", color = Manor.Muted) },
                maxLines = 5,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    cursorColor = Manor.Gold,
                    focusedTextColor = Manor.Ivory,
                    unfocusedTextColor = Manor.Ivory,
                    disabledTextColor = Manor.Ivory,
                ),
            )
        }
        if (canSend) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(Manor.Gold).clickable { onSend(text); text = "" },
                contentAlignment = Alignment.Center,
            ) { SendIcon(Manor.Night) }
        } else {
            MicButton(listening = listening, enabled = !sending, onClick = onMic)
        }
    }
}

@Composable
private fun MicButton(listening: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val t = rememberInfiniteTransition(label = "mic")
    val ring by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "ring",
    )
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        if (listening) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(
                    Manor.Gold.copy(alpha = (1f - ring) * 0.5f),
                    radius = size.minDimension / 2f * (0.8f + 0.2f * ring),
                )
            }
        }
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(if (listening) Manor.Gold else Manor.GoldDeep)
                .border(1.dp, Manor.Gold.copy(alpha = 0.6f), CircleShape)
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (listening) StopIcon(Manor.Night) else MicIcon(Manor.Gold)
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
