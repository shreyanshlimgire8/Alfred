package com.alfred.app

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val PHOTOS = "M4 5h16v14H4z M4 16l5-5l4 4l3-3l4 4 M15 9h1"
private const val FILES = "M6 3h8l4 4v14H6z M14 3v5h4"

/** The model's reasoning. Open while it is still thinking, then folded away behind a tap. */
@Composable
fun Thoughts(text: String, live: Boolean) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().animateContentSize().clip(shape).border(1.dp, Manor.Hairline, shape)
            .clickable { open = !open }.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val title = if (live) "Thinking\u2026" else "Thought process"
        Text(title + if (open) "  \u25b4" else "  \u25be", color = Manor.Gold, fontSize = 13.sp)
        val shown = when {
            open -> text.trim()
            live -> text.trim().lines().filter { it.isNotBlank() }.takeLast(8).joinToString("\n")
            else -> ""
        }
        if (shown.isNotEmpty()) {
            Text(shown.replace("**", ""), color = Manor.Muted, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
}

/** Next questions written for this conversation. */
@Composable
fun FollowUps(ideas: List<String>, onPick: (String) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ideas.forEach { idea ->
            Row(
                Modifier.fillMaxWidth().clip(shape).background(Manor.Panel).pressable { onPick(idea) }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("\u21aa", color = Manor.Gold, fontSize = 17.sp)
                Text(idea, color = Manor.Ivory, fontSize = 15.sp, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachSheet(
    onDismiss: () -> Unit,
    camera: () -> Unit,
    photos: () -> Unit,
    files: () -> Unit,
    talk: () -> Unit,
    guide: () -> Unit,
) {
    fun then(action: () -> Unit): () -> Unit = {
        onDismiss()
        action()
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Manor.Panel) {
        Column(Modifier.navigationBarsPadding().padding(start = 18.dp, end = 18.dp, bottom = 16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Big("Camera", Icons24.CAMERA, Modifier.weight(1f), then(camera))
                Big("Photos", PHOTOS, Modifier.weight(1f), then(photos))
                Big("Files", FILES, Modifier.weight(1f), then(files))
            }
            Line("Talk out loud", Icons24.TALK, then(talk))
            Line("Show me how", Icons24.GUIDE, then(guide))
        }
    }
}

@Composable
private fun Big(label: String, icon: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(Manor.PanelHigh).clickable(onClick = onClick)
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LineIcon(icon, Manor.Gold, 26.dp)
        Text(label, color = Manor.Ivory, fontSize = 13.sp)
    }
}

@Composable
private fun Line(label: String, icon: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, Manor.IvorySoft, 22.dp)
        Text(label, color = Manor.Ivory, fontSize = 16.sp, modifier = Modifier.padding(start = 16.dp))
    }
}
