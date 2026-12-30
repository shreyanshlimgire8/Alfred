package com.alfred.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Debug builds only: the chat screen with sample data, for the emulator screenshots. */
class PreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ClientHints.init(this)
        val screen = intent.getStringExtra("screen").orEmpty()
        val chats = listOf(ConversationSummary("1", "Weekend plans"), ConversationSummary("2", "Physics revision"))
        val messages = listOf(
            ChatMessage(role = "user", content = "Remind me what I have tomorrow and tell Mom I'll be late."),
            ChatMessage(
                role = "assistant",
                content = "Tomorrow you have **maths at 9** and football at 5.\n\n- Pack your calculator\n- Leave by 8:30\n\nI've messaged Mom.",
                actions = listOf(ActionItem(id = "a", name = "whatsapp_message", summary = "WhatsApp Mom: I'll be late", status = "done")),
            ),
        )
        val view = ChatView(
            userName = "Shreyansh",
            email = "you@example.com",
            conversations = chats,
            activeId = if (screen == "chat") "1" else null,
            messages = if (screen == "chat") messages else emptyList(),
        )
        setContent {
            AlfredTheme {
                if (screen == "settings") {
                    Box(Modifier.fillMaxSize().background(Manor.Night).systemBarsPadding().padding(16.dp)) {
                        SettingsHome("you@example.com", 2, {}, {}, {})
                    }
                } else {
                    ChatContent(view, ChatActions(), rememberDrawerState(if (screen == "drawer") DrawerValue.Open else DrawerValue.Closed))
                }
            }
        }
    }
}
