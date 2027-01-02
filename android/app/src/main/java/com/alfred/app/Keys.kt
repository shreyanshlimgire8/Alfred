package com.alfred.app

import android.content.Context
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** The person's own AI keys. Kept on the phone and sent only to their own server. */
object Keys {
    private fun prefs(context: Context) = context.getSharedPreferences("alfred_keys", Context.MODE_PRIVATE)

    fun get(context: Context, name: String): String = prefs(context).getString(name, "").orEmpty()

    fun set(context: Context, name: String, value: String) =
        prefs(context).edit().putString(name, value.filter { it.code in 33..126 }).apply()

    fun addTo(request: okhttp3.Request): okhttp3.Request {
        val context = ChatMemory.app ?: return request
        val host = SessionStore(context).loadServer()?.backendUrl?.substringAfter("//")?.substringBefore('/')?.substringBefore(':')
        if (host == null || request.url.host != host) return request
        val builder = request.newBuilder()
        get(context, "gemini").takeIf { it.isNotEmpty() }?.let { builder.header("X-Alfred-Gemini-Key", it) }
        get(context, "tavily").takeIf { it.isNotEmpty() }?.let { builder.header("X-Alfred-Tavily-Key", it) }
        return builder.build()
    }
}

/** Invitations, which only the server's owner can see or change. */
private fun invites(context: Context, action: String, email: String): List<String> {
    val store = SessionStore(context)
    val server = store.loadServer() ?: error("No server is set up.")
    var session = store.load() ?: error("Sign in first.")
    if (session.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
        session = runBlocking { AuthRepository(store).refresh(session) }
        store.save(session)
    }
    val body = JSONObject().put("action", action).put("email", email).toString()
    val request = Request.Builder().url(server.backendUrl + "/invites")
        .header("Authorization", "Bearer ${session.accessToken}")
        .post(body.toRequestBody(Http.jsonMedia)).build()
    return Http.client.newCall(request).execute().use { response ->
        val text = response.body?.string().orEmpty()
        if (response.code == 403) error("Only the owner can invite people.")
        if (!response.isSuccessful) error("The server could not do that (${response.code}).")
        val list = JSONObject(text).getJSONArray("emails")
        (0 until list.length()).map { list.getString(it) }
    }
}

@Composable
fun KeyFields() {
    val context = LocalContext.current.applicationContext
    var gemini by remember { mutableStateOf(Keys.get(context, "gemini")) }
    var tavily by remember { mutableStateOf(Keys.get(context, "tavily")) }
    OutlinedTextField(
        gemini, { gemini = it; Keys.set(context, "gemini", it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(),
        label = { Text("Gemini API key (free at aistudio.google.com)") },
    )
    OutlinedTextField(
        tavily, { tavily = it; Keys.set(context, "tavily", it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(),
        label = { Text("Tavily key, optional, for web search") },
    )
}

@Composable
fun KeysScreen(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf(emptyList<String>()) }
    var email by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    fun call(action: String, address: String) {
        scope.launch {
            try {
                people = withContext(Dispatchers.IO) { invites(context, action, address) }
                note = ""
            } catch (e: Exception) {
                note = e.message.orEmpty()
            }
        }
    }
    LaunchedEffect(Unit) { call("list", "") }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Manor.Night).safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("\u2190  Back", color = Manor.Gold, fontSize = 15.sp, modifier = Modifier.clickable(onClick = onClose))
            Text("Keys", fontFamily = Serif, fontSize = 30.sp, color = Manor.Ivory)
            KeyFields()
            Text("People", fontFamily = Serif, fontSize = 30.sp, color = Manor.Ivory)
            Text("Only emails listed here can create an account on your server.", color = Manor.Muted, fontSize = 13.sp)
            people.forEach { person ->
                Row(Modifier.fillMaxWidth()) {
                    Text(person, color = Manor.Ivory, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text("Remove", color = Manor.Danger, fontSize = 13.sp, modifier = Modifier.clickable { call("remove", person) }.padding(6.dp))
                }
            }
            OutlinedTextField(email, { email = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text("Their email") })
            Text(
                "Invite", color = Manor.Gold, fontSize = 15.sp,
                modifier = Modifier.clickable(enabled = email.contains('@')) {
                    call("add", email.trim())
                    email = ""
                }.padding(8.dp),
            )
            if (note.isNotEmpty()) Text(note, color = Manor.Muted, fontSize = 13.sp)
        }
    }
}
