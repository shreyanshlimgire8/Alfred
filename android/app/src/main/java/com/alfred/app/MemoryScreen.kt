package com.alfred.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MemoryScreen(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var chats by remember { mutableStateOf(emptyList<ChatMemory.Chat>()) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var doomed by remember { mutableStateOf("") }
    suspend fun reload() {
        chats = withContext(Dispatchers.IO) { ChatMemory.chats(context) }
    }
    LaunchedEffect(Unit) { reload() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                busy = true
                note = "Reading the chat\u2026"
                note = withContext(Dispatchers.IO) { MediaMemory.importAll(context, uris) }
                reload()
                busy = false
            }
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Manor.Night).safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("\u2190  Back", color = Manor.Gold, fontSize = 15.sp, modifier = Modifier.clickable(onClick = onClose))
            Text("Memory", fontFamily = Serif, fontSize = 34.sp, color = Manor.Ivory)
            Text(
                "Chats stay on this phone. When you ask about one, that chat (all of it if it is small enough) goes to Gemini. " +
                    "Name the person in your question.",
                color = Manor.Muted, fontSize = 14.sp, lineHeight = 20.sp,
            )
            Text(
                "Import a WhatsApp chat", color = Manor.Night, fontSize = 15.sp,
                modifier = Modifier.clip(CircleShape).background(Manor.Gold)
                    .clickable(enabled = !busy) { picker.launch(arrayOf("*/*")) }
                    .padding(horizontal = 22.dp, vertical = 13.dp),
            )
            if (note.isNotEmpty()) Text(note, color = Manor.IvorySoft, fontSize = 14.sp)
            WhatsAppFolder()
            chats.forEach { chat ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Manor.Panel).padding(16.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(chat.name, color = Manor.Ivory, fontSize = 16.sp)
                        Text("${chat.messages} messages, ${chat.from} to ${chat.to}", color = Manor.Muted, fontSize = 12.sp)
                        MediaButtons(chat.name)
                        ChatExtrasRow(chat.name) { scope.launch { reload() } }
                        StudyRow(chat.name)
                    }
                    Text(
                        if (doomed == chat.name) "Tap again" else "Delete", color = Manor.Danger, fontSize = 13.sp,
                        modifier = Modifier.clickable(enabled = !busy) {
                            if (doomed != chat.name) {
                                doomed = chat.name
                            } else {
                                scope.launch {
                                    withContext(Dispatchers.IO) { ChatMemory.delete(context, chat.name) }
                                    reload()
                                }
                            }
                        }.padding(8.dp),
                    )
                }
            }
        }
    }
}
