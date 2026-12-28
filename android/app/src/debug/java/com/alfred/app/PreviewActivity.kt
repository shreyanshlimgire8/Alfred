package com.alfred.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState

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
                content = "Tomorrow you have **maths at 9** and football at 5. I've messaged Mom.",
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
                ChatContent(view, ChatActions(), rememberDrawerState(if (screen == "drawer") DrawerValue.Open else DrawerValue.Closed))
            }
        }
    }
}
