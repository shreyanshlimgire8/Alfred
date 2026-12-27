package com.alfred.app

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** "Share, then Alfred": read selected text aloud, summarise it or draft a reply. Nothing is sent for you. */
class ShareActivity : ComponentActivity() {
    private var passage = ""
    private var result by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var voice: TextToSpeech? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        passage = intent.sharedText().orEmpty().take(6000)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
    }

    override fun onDestroy() {
        voice?.shutdown()
        super.onDestroy()
    }

    private fun read() {
        val words = result.ifEmpty { passage }.take(3900)
        val ready = voice
        if (ready != null) {
            ready.speak(words, TextToSpeech.QUEUE_FLUSH, null, "share")
        } else {
            voice = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) voice?.speak(words, TextToSpeech.QUEUE_FLUSH, null, "share")
            }
        }
    }

    private fun ask(action: TextAction) {
        if (busy) return
        busy = true
        result = "Working\u2026"
        lifecycleScope.launch {
            result = runCatching { withContext(Dispatchers.IO) { send(action) } }
                .getOrElse { it.message ?: "That did not work." }
            busy = false
        }
    }

    private suspend fun send(action: TextAction): String {
        val store = SessionStore(applicationContext)
        val server = store.loadServer() ?: error("Open Alfred and sign in first.")
        var session = store.load() ?: error("Open Alfred and sign in first.")
        if (session.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
            session = AuthRepository(store).refresh(session)
            store.save(session)
        }
        val body = buildJsonObject {
            put("instruction", action.prompt)
            put("text", passage)
        }.toString()
        val request = Request.Builder()
            .url(server.backendUrl + "/text")
            .header("Authorization", "Bearer ${session.accessToken}")
            .post(body.toRequestBody(Http.jsonMedia))
            .build()
        return Http.streamClient.newCall(request).execute().use { response ->
            val json = runCatching { Http.json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject }.getOrNull()
            val field = if (response.isSuccessful) "answer" else "detail"
            json?.get(field)?.jsonPrimitive?.contentOrNull ?: "The server did not answer (${response.code})."
        }
    }

    @Composable
    private fun Screen() {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Share with Alfred", style = MaterialTheme.typography.headlineSmall)
            Text(if (passage.isEmpty()) "No text was shared." else passage.take(600))
            if (passage.isNotEmpty()) {
                Row(Modifier.fillMaxWidth()) {
                    TextButton(onClick = { read() }) { Text("Read aloud") }
                    TextButton(onClick = { ask(TextAction.SUMMARY) }, enabled = !busy) { Text("Summarise") }
                    TextButton(onClick = { ask(TextAction.REPLY) }, enabled = !busy) { Text("Draft reply") }
                }
            }
            if (result.isNotEmpty()) {
                Text(result)
                Button(
                    onClick = {
                        getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Alfred", result))
                    },
                    enabled = !busy,
                ) { Text("Copy") }
            }
        }
    }
}
