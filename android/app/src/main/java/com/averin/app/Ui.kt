package com.averin.app

import android.net.Uri
import android.os.Build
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import kotlinx.coroutines.launch

@Composable
fun AverinTheme(content: @Composable () -> Unit) {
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
fun AverinApp(vm: AverinViewModel = viewModel()) {
    AverinTheme {
        Surface(Modifier.fillMaxSize()) {
            when {
                vm.state.server == null -> SetupScreen(vm)
                vm.state.session == null -> AuthScreen(vm)
                else -> ChatScreen(vm)
            }
        }
    }
}

private fun hostOf(url: String?): String = url?.let { Uri.parse(it).host } ?: ""

@Composable
fun SetupScreen(vm: AverinViewModel) {
    val s = vm.state
    var url by rememberSaveable { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Averin", style = MaterialTheme.typography.displaySmall)
        Text("Connect to your own server", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(16.dp))
        Text(
            "Averin runs on your own free backend and Supabase project, so your chats stay in your accounts. " +
                "Set it up first (see the guide in the GitHub repository), then enter the backend address.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Backend address") },
            placeholder = { Text("https://my-averin.vercel.app") },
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
fun AuthScreen(vm: AverinViewModel) {
    val s = vm.state
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    val ready = !s.authBusy && email.isNotBlank() && password.length >= 6

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Averin", style = MaterialTheme.typography.displaySmall)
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
fun ChatScreen(vm: AverinViewModel) {
    val s = vm.state
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(s.messages.size) {
        if (s.messages.isNotEmpty()) listState.animateScrollToItem(s.messages.lastIndex)
    }

    if (showSettings) {
        BotSettingsDialog(
            profile = s.profile,
            onSave = { vm.saveProfile(it); showSettings = false },
            onDismiss = { showSettings = false },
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
                Text("Chats", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(16.dp, 8.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    s.conversations.forEach { c ->
                        NavigationDrawerItem(
                            label = { Text(c.title, maxLines = 1) },
                            selected = c.id == s.activeId,
                            onClick = { vm.openConversation(c.id); scope.launch { drawer.close() } },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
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
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (s.messages.isEmpty()) {
                        item { Text("Say hello to ${s.profile.botName}.", style = MaterialTheme.typography.bodyLarge) }
                    }
                    items(s.messages) { Bubble(it) }
                    if (s.sending) item { Text("${s.profile.botName} is thinking...", style = MaterialTheme.typography.bodySmall) }
                }
                s.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp))
                }
                InputBar(botName = s.profile.botName, sending = s.sending, onSend = vm::send)
            }
        }
    }
}

@Composable
fun Bubble(m: ChatMessage) {
    val mine = m.role == "user"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Text(m.content, Modifier.padding(12.dp))
        }
    }
}

@Composable
fun InputBar(botName: String, sending: Boolean, onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Row(
        Modifier.fillMaxWidth().padding(8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f),
            placeholder = { Text("Message $botName") },
            maxLines = 5,
        )
        Button(onClick = { onSend(text); text = "" }, enabled = text.isNotBlank() && !sending) { Text("Send") }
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
