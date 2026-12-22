package com.alfred.app.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Where the owner writes how Alfred should say names the voice gets wrong or skips. */
@Composable
fun PronunciationPanel() {
    val ctx = LocalContext.current
    val settings = remember { VoiceSettingsRepository(ctx) }
    var text by remember { mutableStateOf(settings.pronunciations) }
    Text("How names sound", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "If Alfred says a name wrongly or skips it, write it here, one per line, as: name = how it sounds. " +
                    "For example: Siya = See ya",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it.take(4000)
                    settings.pronunciations = text
                },
                label = { Text("Names") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
            )
        }
    }
}
