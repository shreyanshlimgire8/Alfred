package com.alfred.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Export chat" in WhatsApp can be sent straight here, which updates that chat's memory. */
class ImportActivity : ComponentActivity() {
    @Suppress("DEPRECATION")
    private fun shared(): List<Uri> =
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        } else {
            listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val files = shared()
        setContent {
            val scope = rememberCoroutineScope()
            var note by remember { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            Column(
                Modifier.fillMaxSize().background(Manor.Night).safeDrawingPadding().padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text("Alfred memory", fontFamily = Serif, fontSize = 30.sp, color = Manor.Ivory)
                Text(
                    note.ifEmpty { "${files.size} files were shared. Only import chats that you exported yourself." },
                    color = Manor.IvorySoft, fontSize = 15.sp,
                )
                if (!busy && note.isEmpty() && files.isNotEmpty()) {
                    // Nothing is stored until this is tapped: any app can open this screen.
                    Text(
                        "Import", color = Manor.Gold, fontSize = 18.sp,
                        modifier = Modifier.clickable {
                            busy = true
                            note = "Importing\u2026"
                            scope.launch {
                                note = withContext(Dispatchers.IO) {
                                    val result = MediaMemory.importAll(applicationContext, files)
                                    if (Gallery.connected()) Gallery.freeCopies(applicationContext)
                                    result
                                }
                                busy = false
                            }
                        }.padding(vertical = 10.dp),
                    )
                }
                Text("Close", color = Manor.Muted, fontSize = 16.sp, modifier = Modifier.clickable { finish() }.padding(vertical = 10.dp))
            }
        }
    }
}
