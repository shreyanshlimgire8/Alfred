package com.alfred.app.access

import com.alfred.app.ApiException
import com.alfred.app.AuthRepository
import com.alfred.app.ClientHints
import com.alfred.app.Http
import com.alfred.app.Session
import com.alfred.app.SessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** The server calls that make Alfred accurate and capable: speech to text, phone control, auto and live chat. */
class AssistApi(private val store: SessionStore, private val auth: AuthRepository) {
    private companion object {
        // A thinking model can take well over OkHttp's usual 10 seconds to answer.
        val client by lazy {
            Http.streamClient.newBuilder()
                .readTimeout(75, TimeUnit.SECONDS)
                .callTimeout(90, TimeUnit.SECONDS)
                .build()
        }
    }

    private suspend fun validSession(): Session {
        var s = store.load() ?: throw ApiException(401, "Signed out")
        if (s.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
            s = auth.refresh(s)
            store.save(s)
        }
        return s
    }

    private suspend fun post(path: String, body: String, headers: Map<String, String> = emptyMap()): String {
        val server = store.loadServer() ?: throw ApiException(401, "No server configured")
        val session = validSession()
        val builder = Request.Builder()
            .url(server.backendUrl + path)
            .header("Authorization", "Bearer ${session.accessToken}")
            .post(body.toRequestBody(Http.jsonMedia))
        headers.forEach { (name, value) -> builder.header(name, value) }
        val request = builder.build()
        val (code, text) = withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { it.code to (it.body?.string() ?: "") }
            } catch (e: InterruptedIOException) {
                throw ApiException(408, "The server took too long to answer.")
            } catch (e: IOException) {
                throw ApiException(0, "Network problem: ${e.javaClass.simpleName}")
            }
        }
        if (code !in 200..299) {
            val detail = runCatching { Http.json.parseToJsonElement(text).jsonObject["detail"]?.jsonPrimitive?.contentOrNull }
                .getOrNull() ?: "Request failed"
            throw ApiException(code, detail)
        }
        return text
    }

    /** Turns a recording (WAV, base64) into text with the server's speech recognition. Empty if nothing was said. */
    suspend fun transcribe(wavBase64: String, hint: String): String {
        val body = buildJsonObject {
            put("audio_base64", wavBase64)
            put("mime_type", "audio/wav")
            put("hint", hint)
        }.toString()
        val text = post("/transcribe", body)
        return Http.json.parseToJsonElement(text).jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""
    }

    /** One turn of the phone-control agent: the screen goes up, the next action comes back as JSON. */
    suspend fun agentStep(
        goal: String,
        screen: String,
        history: List<String>,
        apps: List<String>,
        step: Int,
        confirmRisky: Boolean = false,
    ): JsonObject {
        val body = buildJsonObject {
            put("goal", goal)
            put("screen", screen)
            putJsonArray("history") { history.forEach { add(it) } }
            putJsonArray("apps") { apps.forEach { add(it) } }
            put("step", step)
            put("confirm_risky", confirmRisky)
        }.toString()
        val text = post("/agent/step", body)
        return Http.json.parseToJsonElement(text).jsonObject["action"]?.jsonObject ?: JsonObject(emptyMap())
    }

    /** A step judged from a picture of the screen (JPEG, base64). */
    suspend fun agentLook(goal: String, image: String, history: List<String>, about: String, taps: Int): JsonObject {
        val body = buildJsonObject {
            put("goal", goal.take(300))
            put("image", image)
            putJsonArray("history") { history.takeLast(20).forEach { add(it) } }
            put("about", about)
            put("taps", taps)
        }.toString()
        val text = post("/agent/look", body)
        return Http.json.parseToJsonElement(text).jsonObject["action"]?.jsonObject ?: JsonObject(emptyMap())
    }

    /** A short-lived token and the session settings for live voice. */
    suspend fun liveSession(clientTime: String, timezone: String): JsonObject {
        val body = buildJsonObject {
            put("client_time", clientTime)
            put("timezone", timezone)
        }.toString()
        val headers = HashMap<String, String>()
        if (ClientHints.city.isNotEmpty()) headers["X-Alfred-City"] = URLEncoder.encode(ClientHints.city, "UTF-8")
        val memory = ClientHints.memories().joinToString("\n")
        if (memory.isNotEmpty()) headers["X-Alfred-Memory"] = URLEncoder.encode(memory, "UTF-8")
        return Http.json.parseToJsonElement(post("/live/session", body, headers)).jsonObject
    }

    /** Has the server check (or, for a web search, run) a tool the live model asked for. */
    suspend fun liveTool(name: String, args: JsonObject): JsonObject {
        val body = buildJsonObject {
            put("name", name)
            put("args", args)
        }.toString()
        return Http.json.parseToJsonElement(post("/live/tool", body)).jsonObject
    }

    /** The next message for an auto chat, or null when the owner should take over. */
    suspend fun chatReply(contact: String, instructions: String, lines: List<Pair<Boolean, String>>): String? {
        val body = buildJsonObject {
            put("contact", contact)
            put("instructions", instructions.take(300))
            putJsonArray("messages") {
                lines.forEach { (mine, text) ->
                    add(
                        buildJsonObject {
                            put("me", mine)
                            put("text", text)
                        },
                    )
                }
            }
        }.toString()
        val text = post("/chat/reply", body)
        return Http.json.parseToJsonElement(text).jsonObject["reply"]?.jsonPrimitive?.contentOrNull
    }
}
