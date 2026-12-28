package com.alfred.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalTime

/** Everything the chat screen shows. */
data class ChatView(
    val botName: String = "Alfred",
    val email: String = "",
    val userName: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val conversations: List<ConversationSummary> = emptyList(),
    val activeId: String? = null,
    val sending: Boolean = false,
    val listening: Boolean = false,
    val partial: String = "",
    val error: String? = null,
    val notes: Map<String, String> = emptyMap(),
)

/** Everything the chat screen can ask for. */
class ChatActions(
    val send: (String) -> Unit = {},
    val mic: () -> Unit = {},
    val newChat: () -> Unit = {},
    val open: (String) -> Unit = {},
    val rename: (ConversationSummary) -> Unit = {},
    val delete: (ConversationSummary) -> Unit = {},
    val deleteAll: () -> Unit = {},
    val settings: () -> Unit = {},
    val signOut: () -> Unit = {},
    val camera: () -> Unit = {},
    val talk: () -> Unit = {},
)

private val NAME = Regex("\\bname is ([\\p{L}]+)", RegexOption.IGNORE_CASE)

private fun greeting(name: String): String {
    val hour = LocalTime.now().hour
    val time = when {
        hour in 5..11 -> "Good morning"
        hour in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }
    return if (name.isEmpty()) time else "$time, $name"
}

@Composable
fun ChatScreen(vm: AlfredViewModel, onOpenVoiceLab: () -> Unit, onOpenSettings: () -> Unit) {
    val s = vm.state
    val ctx = LocalContext.current
    var renameTarget by remember { mutableStateOf<ConversationSummary?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationSummary?>(null) }
    var confirmDeleteAll by remember { mutableStateOf(false) }
    val name = remember(s.messages.size) {
        ClientHints.memories().firstNotNullOfOrNull { NAME.find(it)?.groupValues?.get(1) }.orEmpty()
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.toggleMic() else vm.onMicDenied()
    }
    // Alfred asks for contacts / call permission the first time an action needs it.
    val actionPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.onPermissionsResult()
    }
    LaunchedEffect(s.pendingPermissions) {
        if (s.pendingPermissions.isNotEmpty()) actionPermissionLauncher.launch(s.pendingPermissions.toTypedArray())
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
            onConfirm = { vm.deleteAllConversations(); confirmDeleteAll = false },
            onDismiss = { confirmDeleteAll = false },
        )
    }

    ChatContent(
        view = ChatView(
            botName = s.profile.botName,
            email = s.session?.email ?: "",
            userName = name,
            messages = s.messages,
            conversations = s.conversations,
            activeId = s.activeId,
            sending = s.sending,
            listening = s.listening,
            partial = s.partial,
            error = s.error,
            notes = s.actionNotes,
        ),
        actions = ChatActions(
            send = { vm.send(it) },
            mic = {
                if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    vm.toggleMic()
                } else {
                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            newChat = { vm.newChat() },
            open = { vm.openConversation(it) },
            rename = { renameTarget = it },
            delete = { deleteTarget = it },
            deleteAll = { confirmDeleteAll = true },
            settings = onOpenSettings,
            signOut = { vm.signOut() },
            camera = { ctx.startActivity(Intent(ctx, CameraActivity::class.java)) },
            talk = { Talk.start(ctx) },
        ),
    )
}

@Composable
fun ChatContent(view: ChatView, actions: ChatActions, drawer: DrawerState = rememberDrawerState(DrawerValue.Closed)) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var text by rememberSaveable { mutableStateOf("") }
    // The list is reversed (newest at the bottom, growing upward), so it stays pinned while streaming.
    LaunchedEffect(view.messages.size) { listState.scrollToItem(0) }
    fun close(then: () -> Unit) {
        scope.launch { drawer.close() }
        then()
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Manor.Drawer) {
                Text(
                    view.botName, fontFamily = FontFamily.Serif, fontSize = 26.sp, color = Manor.Ivory,
                    modifier = Modifier.padding(24.dp, 24.dp, 24.dp, 16.dp),
                )
                DrawerItem("+   New chat", Manor.Gold) { close(actions.newChat) }
                DrawerItem("Camera") { close(actions.camera) }
                DrawerItem("Talk out loud") { close(actions.talk) }
                DrawerItem("Show me how\u2026") { close { text = "Show me how to " } }
                Text(
                    "Recents", fontSize = 12.sp, color = Manor.Muted,
                    modifier = Modifier.padding(26.dp, 18.dp, 16.dp, 6.dp),
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    view.conversations.forEach { c ->
                        key(c.id) {
                            ConversationRow(
                                conversation = c,
                                selected = c.id == view.activeId,
                                onOpen = { close { actions.open(c.id) } },
                                onRename = { actions.rename(c) },
                                onDelete = { actions.delete(c) },
                            )
                        }
                    }
                }
                if (view.conversations.isNotEmpty()) DrawerItem("Delete all chats", Manor.Danger) { close(actions.deleteAll) }
                DrawerItem("Settings") { close(actions.settings) }
                DrawerItem("Sign out  \u00b7  ${view.email}", Manor.Muted) { actions.signOut() }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().background(Manor.Night).systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTap({ scope.launch { drawer.open() } }) { MenuIcon(Manor.IvorySoft) }
                val title = view.conversations.firstOrNull { it.id == view.activeId }?.title.orEmpty()
                Text(
                    title, maxLines = 1, color = Manor.IvorySoft, fontSize = 15.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                IconTap(actions.newChat) { PlusIcon(Manor.IvorySoft) }
            }
            if (view.messages.isEmpty()) {
                Welcome(view.userName, actions.send, Modifier.weight(1f).fillMaxWidth())
            } else {
                val newestFirst = view.messages.asReversed()
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    state = listState,
                    reverseLayout = true,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    itemsIndexed(newestFirst) { index, m ->
                        // Only the latest reply can be asked for again.
                        val again = newestFirst.drop(index + 1).firstOrNull { it.role == "user" }?.content
                        MessageView(
                            m, view.notes,
                            retry = if (index == 0 && !view.sending && again != null) ({ actions.send(again) }) else null,
                        )
                    }
                }
            }
            view.error?.let {
                Text(it, color = Manor.Danger, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            }
            Composer(view, actions, text) { text = it }
        }
    }
}

@Composable
private fun DrawerItem(label: String, color: Color = Manor.Ivory, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(label, color = color, fontSize = 15.sp, maxLines = 1)
    }
}

@Composable
private fun Welcome(userName: String, onPick: (String) -> Unit, modifier: Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("\u2733", color = Manor.Gold, fontSize = 40.sp)
        Spacer(Modifier.height(12.dp))
        Text(
            greeting(userName), fontFamily = FontFamily.Serif, fontSize = 30.sp, lineHeight = 38.sp,
            color = Manor.Ivory, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        listOf(
            "Brief me" to "Brief me",
            "What's on my calendar?" to "What's on my calendar this week?",
            "Read my notifications" to "Read my notifications",
        ).forEach { (label, prompt) ->
            Suggestion(label) { onPick(prompt) }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun MessageView(m: ChatMessage, notes: Map<String, String>, retry: (() -> Unit)?) {
    val ctx = LocalContext.current
    val mine = m.role == "user"
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (mine) {
            Box(
                Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(20.dp)).background(Manor.Bubble)
                    .padding(horizontal = 16.dp, vertical = 11.dp),
            ) {
                Text(m.content, color = Manor.Ivory, fontSize = 16.sp, lineHeight = 23.sp)
            }
        } else if (m.content.isEmpty() && m.actions.isEmpty()) {
            Text("\u2733  Thinking\u2026", color = Manor.Gold, fontSize = 15.sp)
        } else if (m.content.isNotEmpty()) {
            val shown = remember(m.content) { markdownText(m.content, Manor.Ivory, Manor.PanelHigh) }
            Text(shown, color = Manor.Ivory, fontFamily = FontFamily.Serif, fontSize = 17.sp, lineHeight = 27.sp)
        }
        m.actions.forEach { a -> ActionCard(a, notes[a.id]) }
        if (!mine && m.content.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(
                    "Copy", color = Manor.Muted, fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        ctx.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Alfred", m.content))
                    },
                )
                if (retry != null) Text("Retry", color = Manor.Muted, fontSize = 13.sp, modifier = Modifier.clickable(onClick = retry))
            }
        }
    }
}

/** What Alfred did on the phone, and whether it worked. */
@Composable
private fun ActionCard(a: ActionItem, note: String?) {
    val failed = a.status == "failed"
    val done = a.status == "done" || a.status == "approved"
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).border(1.dp, Manor.Hairline, shape).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val dot = if (failed) Manor.Danger else if (done) Color(0xFF7BC47F) else Manor.Gold
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Column(Modifier.padding(start = 12.dp)) {
            Text(a.summary, fontSize = 14.sp, color = Manor.IvorySoft)
            val status = when (a.status) {
                "running" -> "Working\u2026"
                "done", "approved" -> "Done"
                "failed" -> note ?: "Failed"
                "rejected" -> "Dismissed"
                else -> "Not run"
            }
            Text(status, fontSize = 12.sp, color = if (failed) Manor.Danger else Manor.Muted)
        }
    }
}

/** The input card: the text on top, and underneath the add button, the model and the mic or send button. */
@Composable
private fun Composer(view: ChatView, actions: ChatActions, text: String, onText: (String) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(ClientHints.model) }
    val canSend = text.isNotBlank() && !view.sending && !view.listening
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().padding(10.dp).clip(shape).background(Manor.Panel)
            .border(1.dp, if (view.listening) Manor.Gold else Manor.Hairline, shape).padding(8.dp),
    ) {
        TextField(
            value = if (view.listening && view.partial.isNotEmpty()) view.partial else text,
            onValueChange = onText,
            enabled = !view.listening,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(if (view.listening) "Listening\u2026" else "Chat with ${view.botName}", color = Manor.Muted) },
            maxLines = 6,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                cursorColor = Manor.Gold,
            ),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box {
                IconTap({ adding = true }, Modifier.border(1.dp, Manor.Hairline, CircleShape)) { PlusIcon(Manor.IvorySoft) }
                DropdownMenu(expanded = adding, onDismissRequest = { adding = false }) {
                    DropdownMenuItem(text = { Text("Take a photo") }, onClick = { adding = false; actions.camera() })
                    DropdownMenuItem(text = { Text("Talk out loud") }, onClick = { adding = false; actions.talk() })
                    DropdownMenuItem(text = { Text("Show me how\u2026") }, onClick = { adding = false; onText("Show me how to ") })
                }
            }
            Box(Modifier.weight(1f).padding(start = 8.dp)) {
                val label = if (model == "auto") "Auto" else model.removePrefix("gemini-").replaceFirstChar { it.uppercase() }
                Text(
                    "$label  \u25be", color = Manor.Muted, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { choosing = true }.padding(8.dp),
                )
                DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    MODELS.forEach { (id, description) ->
                        DropdownMenuItem(
                            text = { Text(description, color = if (id == model) Manor.Gold else Manor.Ivory) },
                            onClick = { model = id; ClientHints.model = id; choosing = false },
                        )
                    }
                }
            }
            val filled = canSend || view.listening
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (filled) Manor.Gold else Manor.PanelHigh)
                    .clickable(enabled = !view.sending) {
                        if (canSend) {
                            actions.send(text)
                            onText("")
                        } else {
                            actions.mic()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    view.listening -> StopIcon(Color.White)
                    canSend -> SendIcon(Color.White)
                    else -> MicIcon(Manor.Ivory)
                }
            }
        }
    }
}
