package com.alfred.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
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
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/** "Alfred Camera": take a photo and ask about it. The photo is not kept. */
class CameraActivity : ComponentActivity() {
    private var target: Uri? = null
    private var photo by mutableStateOf<Bitmap?>(null)
    private var answer by mutableStateOf("")
    private var question by mutableStateOf("")
    private var busy by mutableStateOf(false)

    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val uri = target ?: return@registerForActivityResult
        if (taken) {
            runCatching { load(uri) }
                .onSuccess { photo = it; answer = "" }
                .onFailure { answer = "I could not open that photo." }
        }
        runCatching { contentResolver.delete(uri, null, null) }
        target = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        target = savedInstanceState?.getString("target")?.let { Uri.parse(it) }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
        if (savedInstanceState == null) takePhoto()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        target?.let { outState.putString("target", it.toString()) }
    }

    private fun takePhoto() {
        if (Build.VERSION.SDK_INT < 29) {
            answer = "Alfred Camera needs Android 10 or newer."
            return
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "alfred_look_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        }
        runCatching {
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("no file")
            target = uri
            camera.launch(uri)
        }.onFailure { answer = "I could not open the camera." }
    }

    /** At most 1280 pixels on the long side, which is enough to read signs and pages. */
    private fun load(uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT < 28) error("unsupported")
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > 1280) {
                val scale = 1280f / long
                decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            }
        }
    }

    private fun ask(text: String) {
        val bitmap = photo ?: return
        if (busy || text.isBlank()) return
        busy = true
        answer = "Looking\u2026"
        lifecycleScope.launch {
            answer = runCatching { withContext(Dispatchers.IO) { send(bitmap, text) } }
                .getOrElse { it.message ?: "That did not work." }
            busy = false
        }
    }

    private suspend fun send(bitmap: Bitmap, text: String): String {
        val store = SessionStore(applicationContext)
        val server = store.loadServer() ?: error("Open Alfred and sign in first.")
        var session = store.load() ?: error("Open Alfred and sign in first.")
        if (session.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
            session = AuthRepository(store).refresh(session)
            store.save(session)
        }
        val bytes = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, bytes)
        val body = buildJsonObject {
            put("question", text.take(500))
            put("image", Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP))
        }.toString()
        val request = Request.Builder()
            .url(server.backendUrl + "/see")
            .header("Authorization", "Bearer ${session.accessToken}")
            .post(body.toRequestBody(Http.jsonMedia))
            .build()
        val client = Http.streamClient.newBuilder().readTimeout(75, TimeUnit.SECONDS).build()
        return client.newCall(request).execute().use { response ->
            val json = runCatching { Http.json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject }.getOrNull()
            val field = if (response.isSuccessful) "answer" else "detail"
            json?.get(field)?.jsonPrimitive?.contentOrNull ?: "The server did not answer (${response.code})."
        }
    }

    @androidx.compose.runtime.Composable
    private fun Screen() {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Alfred Camera", style = MaterialTheme.typography.headlineSmall)
            photo?.let { Image(it.asImageBitmap(), "Your photo", Modifier.fillMaxWidth().heightIn(max = 320.dp)) }
            Button(onClick = { takePhoto() }, enabled = !busy) { Text(if (photo == null) "Take photo" else "Retake") }
            if (photo != null) {
                Row {
                    TextButton(onClick = { ask("What is this?") }, enabled = !busy) { Text("What is this?") }
                    TextButton(onClick = { ask("Translate the text into English.") }, enabled = !busy) { Text("Translate") }
                    TextButton(onClick = { ask("Solve this.") }, enabled = !busy) { Text("Solve") }
                }
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Ask about this photo") },
                )
                Button(onClick = { ask(question) }, enabled = !busy && question.isNotBlank()) { Text("Ask") }
            }
            if (answer.isNotEmpty()) Text(answer)
        }
    }
}
