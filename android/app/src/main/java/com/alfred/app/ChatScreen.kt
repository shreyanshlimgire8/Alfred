package com.alfred.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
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
    val sendFile: (String, Attachment) -> Unit = { _, _ -> },
    val stop: () -> Unit = {},
    val redo: (Int, String) -> Unit = { _, _ -> },
    val readAloud: (String) -> Unit = {},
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
            sendFile = { words, file -> vm.send(words, file) },
            stop = { vm.stopReply() },
            redo = { index, words -> vm.redo(index, words) },
            readAloud = { vm.readAloud(it) },
        ),
    )
}

@Composable
fun ChatContent(view: ChatView, actions: ChatActions, drawer: DrawerState = rememberDrawerState(DrawerValue.Closed)) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var text by rememberSaveable { mutableStateOf("") }
    var editing by remember(view.activeId) { mutableStateOf<Int?>(null) }
    var file by remember { mutableStateOf<Attachment?>(null) }
    var problem by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("alfred_ui", android.content.Context.MODE_PRIVATE) }
    var pins by remember { mutableStateOf(prefs.getStringSet("pins", emptySet()).orEmpty().toSet()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val (picked, why) = withContext(Dispatchers.IO) { Attach.read(context, uri) }
                file = picked
                problem = why
            }
        }
    }
    val away by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 300 } }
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
                Row(Modifier.padding(18.dp, 18.dp, 18.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Monogram(34.dp)
                    Text(view.botName, fontFamily = Serif, fontSize = 32.sp, color = Manor.Ivory, modifier = Modifier.padding(start = 14.dp))
                }
                DrawerItem("Camera", Icons24.CAMERA) { close(actions.camera) }
                DrawerItem("Talk out loud", Icons24.TALK) { close(actions.talk) }
                DrawerItem("Show me how", Icons24.GUIDE) { close { text = "Show me how to " } }
                SearchBox(search) { search = it }
                Row(Modifier.fillMaxWidth().padding(26.dp, 14.dp, 22.dp, 4.dp)) {
                    Text("Chats", fontSize = 13.sp, color = Manor.Muted, modifier = Modifier.weight(1f))
                    if (view.conversations.isNotEmpty()) {
                        Text("Clear all", fontSize = 13.sp, color = Manor.Muted, modifier = Modifier.clickable { close(actions.deleteAll) })
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    var group = ""
                    view.conversations.filter { it.title.contains(search.trim(), ignoreCase = true) }
                        .sortedByDescending { it.id in pins }
                        .forEach { c ->
                            val label = if (c.id in pins) "Pinned" else age(c.updatedAt)
                            if (label != group) {
                                group = label
                                if (label.isNotEmpty()) {
                                    Text(label, fontSize = 12.sp, color = Manor.Gold, modifier = Modifier.padding(26.dp, 12.dp, 0.dp, 2.dp))
                                }
                            }
                            key(c.id) {
                                ConversationRow(
                                    conversation = c,
                                    selected = c.id == view.activeId,
                                    onOpen = { close { actions.open(c.id) } },
                                    onRename = { actions.rename(c) },
                                    onDelete = { actions.delete(c) },
                                    pinned = c.id in pins,
                                    onPin = {
                                        pins = if (c.id in pins) pins - c.id else pins + c.id
                                        prefs.edit().putStringSet("pins", pins).apply()
                                    },
                                )
                            }
                        }
                }
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconTap({ close(actions.settings) }, Modifier.size(52.dp).background(Manor.PanelHigh, CircleShape)) {
                        LineIcon(Icons24.GEAR)
                    }
                    Spacer(Modifier.weight(1f))
                    Row(
                        Modifier.clip(CircleShape).background(Manor.Gold).clickable { close(actions.newChat) }
                            .padding(horizontal = 20.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Icons24.COMPOSE, Manor.Night, 20.dp)
                        Text("New chat", color = Manor.Night, fontSize = 15.sp, modifier = Modifier.padding(start = 10.dp))
                    }
                }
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
                Welcome(view.userName, actions, { text = it }, Modifier.weight(1f).fillMaxWidth())
            } else {
                val lastIndex = view.messages.lastIndex
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
                        reverseLayout = true,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        itemsIndexed(view.messages.asReversed()) { reversed, m ->
                            val index = lastIndex - reversed
                            val asked = (index downTo 0).firstOrNull { view.messages[it].role == "user" }
                            val question = asked?.let { view.messages[it].content.substringBefore("\n\uD83D\uDCCE") }.orEmpty()
                            MessageView(
                                m, view.notes, actions,
                                latest = index == lastIndex && !view.sending,
                                writing = index == lastIndex && view.sending,
                                retry = if (m.role != "user" && asked != null && !view.sending) ({ actions.redo(asked, question) }) else null,
                                edit = if (m.role == "user" && !view.sending) ({ editing = index; text = question }) else null,
                            )
                        }
                    }
                    if (away) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).size(40.dp).clip(CircleShape)
                                .background(Manor.PanelHigh).border(1.dp, Manor.Hairline, CircleShape)
                                .clickable { scope.launch { listState.animateScrollToItem(0) } },
                            contentAlignment = Alignment.Center,
                        ) { LineIcon(Icons24.DOWN, Manor.Ivory, 20.dp) }
                    }
                }
            }
            view.error?.let {
                Text(it, color = Manor.Danger, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            }
            if (problem.isNotEmpty()) {
                Text(problem, color = Manor.Danger, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp))
            }
            editing?.let {
                Chip("Editing your message", "Cancel") { editing = null; text = "" }
            }
            file?.let { Chip(it.name, "Remove") { file = null } }
            Composer(
                view, actions, text, { text = it },
                hasFile = file != null,
                pick = { kind -> problem = ""; picker.launch(kind) },
                send = {
                    val words = text.ifBlank { "What is in this?" }
                    val at = editing
                    val attached = file
                    when {
                        at != null -> actions.redo(at, words)
                        attached != null -> actions.sendFile(words, attached)
                        else -> actions.send(words)
                    }
                    editing = null
                    file = null
                    text = ""
                },
            )
        }
    }
}

@Composable
private fun DrawerItem(label: String, icon: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, Manor.IvorySoft)
        Text(label, color = Manor.Ivory, fontSize = 16.sp, modifier = Modifier.padding(start = 16.dp))
    }
}

@Composable
private fun SearchBox(value: String, onValue: (String) -> Unit) {
    Row(
        Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp).fillMaxWidth().clip(CircleShape)
            .background(Manor.PanelHigh).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(Icons24.SEARCH, Manor.Muted, 18.dp)
        Box(Modifier.padding(start = 10.dp)) {
            if (value.isEmpty()) Text("Search chats", color = Manor.Muted, fontSize = 15.sp)
            BasicTextField(
                value, onValue, singleLine = true, cursorBrush = SolidColor(Manor.Gold),
                textStyle = TextStyle(color = Manor.Ivory, fontSize = 15.sp, fontFamily = Sans),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** "Today", "Yesterday", "This week" or "Earlier". */
private fun age(updatedAt: String): String {
    val day = runCatching {
        OffsetDateTime.parse(updatedAt).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate()
    }.getOrNull() ?: return ""
    val today = LocalDate.now()
    return when {
        !day.isBefore(today) -> "Today"
        day == today.minusDays(1) -> "Yesterday"
        day.isAfter(today.minusDays(7)) -> "This week"
        else -> "Earlier"
    }
}

private val IDEAS = listOf(
    "Plan my day" to "Look at my calendar and plan my day",
    "What did I miss?" to "What did I miss? Read my notifications",
    "Teach me something" to "Teach me something interesting in one minute",
    "Quiz me" to "Quiz me on general knowledge, one question at a time",
    "Help me write" to "Help me write ",
)

@Composable
private fun Welcome(userName: String, actions: ChatActions, onText: (String) -> Unit, modifier: Modifier) {
    val pulse by rememberInfiniteTransition(label = "glow").animateFloat(
        0.85f, 1.15f, infiniteRepeatable(tween(2600), RepeatMode.Reverse), label = "size",
    )
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(vertical = 22.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.fillMaxSize().graphicsLayer { scaleX = pulse; scaleY = pulse }
                    .background(Brush.radialGradient(listOf(Color(0x40E6CBA0), Color.Transparent))),
            )
            Monogram(92.dp)
        }
        Text(
            greeting(userName), fontFamily = Serif, fontSize = 34.sp, lineHeight = 40.sp,
            color = Manor.Ivory, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 22.dp),
        )
        Spacer(Modifier.height(26.dp))
        Column(Modifier.padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile("Brief me", "Your day, in short", Icons24.SUN, Modifier.weight(1f)) { actions.send("Brief me") }
                Tile("Look", "Ask about a photo", Icons24.CAMERA, Modifier.weight(1f), actions.camera)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile("Talk", "Hands free", Icons24.TALK, Modifier.weight(1f), actions.talk)
                Tile("Show me", "Learn your phone", Icons24.GUIDE, Modifier.weight(1f)) { onText("Show me how to ") }
            }
        }
        Row(
            Modifier.padding(top = 18.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IDEAS.forEach { (label, words) ->
                Suggestion(label) { if (words.endsWith(" ")) onText(words) else actions.send(words) }
            }
        }
    }
}

/** A small note above the input box, with one way to dismiss it. */
@Composable
private fun Chip(label: String, action: String, onClick: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 14.dp).clip(RoundedCornerShape(14.dp)).background(Manor.PanelHigh)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Manor.Ivory, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
        Text(action, color = Manor.Gold, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp).clickable(onClick = onClick))
    }
}

@Composable
private fun Tile(title: String, detail: String, icon: String, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.clip(shape).background(Manor.Panel).border(1.dp, Manor.Hairline, shape).clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        LineIcon(icon, Manor.Gold)
        Text(title, color = Manor.Ivory, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))
        Text(detail, color = Manor.Muted, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun MessageView(
    m: ChatMessage,
    notes: Map<String, String>,
    actions: ChatActions,
    latest: Boolean,
    writing: Boolean,
    retry: (() -> Unit)?,
    edit: (() -> Unit)?,
) {
    val ctx = LocalContext.current
    val mine = m.role == "user"
    var chosen by remember { mutableStateOf(false) }
    val copy = {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Alfred", m.content))
    }
    Column(
        Modifier.fillMaxWidth().animateContentSize(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (mine) {
            Box(
                Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp))
                    .background(Manor.Bubble).clickable { chosen = !chosen }
                    .padding(horizontal = 16.dp, vertical = 11.dp),
            ) {
                Text(m.content, color = Manor.Ivory, fontSize = 16.sp, lineHeight = 23.sp)
            }
            if (chosen) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Act(Icons24.COPY, "Copy", copy)
                    if (edit != null) Act(Icons24.EDIT, "Edit", edit)
                }
            }
        } else if (m.content.isEmpty() && m.actions.isEmpty()) {
            Thinking()
        } else if (m.content.isNotEmpty()) {
            Markdown(m.content)
        }
        m.actions.forEach { a -> ActionCard(a, notes[a.id]) }
        if (!mine && m.content.isNotEmpty() && !writing) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Act(Icons24.COPY, "Copy", copy)
                Act(Icons24.SPEAKER, "Read aloud") { actions.readAloud(m.content) }
                Act(Icons24.SHARE, "Share") {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, m.content)
                    ctx.startActivity(Intent.createChooser(send, "Share"))
                }
                if (retry != null) Act(Icons24.RETRY, "Answer again", retry)
            }
        }
        if (!mine && latest && m.content.length > 60) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Suggestion("Shorter") { actions.send("Say that shorter") }
                Suggestion("Explain more") { actions.send("Explain that in more detail") }
                Suggestion("Simpler") { actions.send("Explain that more simply") }
                Suggestion("Example") { actions.send("Give me an example") }
            }
        }
    }
}

@Composable
private fun Act(icon: String, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { LineIcon(icon, Manor.Muted, 17.dp) }
}

/** The logo breathing while the answer is on its way. */
@Composable
private fun Thinking() {
    val beat by rememberInfiniteTransition(label = "thinking").animateFloat(
        0.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alpha",
    )
    Row(Modifier.graphicsLayer { alpha = beat }, verticalAlignment = Alignment.CenterVertically) {
        Monogram(22.dp)
        Text("Thinking\u2026", color = Manor.Gold, fontFamily = Serif, fontSize = 17.sp, modifier = Modifier.padding(start = 12.dp))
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
private fun Composer(
    view: ChatView,
    actions: ChatActions,
    text: String,
    onText: (String) -> Unit,
    hasFile: Boolean,
    pick: (String) -> Unit,
    send: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var adding by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(ClientHints.model) }
    val canSend = (text.isNotBlank() || hasFile) && !view.sending && !view.listening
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
            placeholder = { Text(if (view.listening) "Listening\u2026" else "Ask ${view.botName} anything", color = Manor.Muted) },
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
                    DropdownMenuItem(text = { Text("Attach a photo") }, onClick = { adding = false; pick("image/*") })
                    DropdownMenuItem(text = { Text("Attach a file") }, onClick = { adding = false; pick("*/*") })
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
            if (text.isBlank() && !view.sending && !view.listening) {
                IconTap(actions.talk) { LineIcon(Icons24.TALK, Manor.Gold) }
                Spacer(Modifier.width(4.dp))
            }
            val filled = canSend || view.listening || view.sending
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (filled) Manor.Gold else Manor.PanelHigh)
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        when {
                            view.sending -> actions.stop()
                            canSend -> send()
                            else -> actions.mic()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    view.listening || view.sending -> StopIcon(Manor.Night)
                    canSend -> SendIcon(Manor.Night)
                    else -> MicIcon(Manor.Ivory)
                }
            }
        }
    }
}
