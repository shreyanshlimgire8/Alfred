package com.alfred.app

import kotlinx.serialization.json.jsonArray
import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The user's own deployment: their backend plus the Supabase project it reports. */
@Serializable
data class ServerConfig(
    val backendUrl: String,
    val supabaseUrl: String,
    val supabaseAnonKey: String,
)

@Serializable
data class Session(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSec: Long,
    val email: String,
)

@Serializable
data class ConversationSummary(
    val id: String,
    val title: String,
    @SerialName("updated_at") val updatedAt: String = "",
)

/** An action Alfred ran. status: proposed, running (local only), done, failed, approved/rejected (old). */
@Serializable
data class ActionItem(
    val id: String,
    val name: String,
    val args: JsonObject = JsonObject(emptyMap()),
    val summary: String,
    val status: String = "proposed",
)

@Serializable
data class ChatMessage(
    val id: String = "",
    val role: String,
    val content: String,
    @SerialName("created_at") val createdAt: String = "",
    val actions: List<ActionItem> = emptyList(),
    val thoughts: String = "",
    val suggestions: List<String> = emptyList(),
)

@Serializable
data class ChatRequest(
    @SerialName("conversation_id") val conversationId: String? = null,
    val message: String,
    @SerialName("client_time") val clientTime: String? = null,
    val timezone: String? = null,
    val attachment: Attachment? = null,
    @SerialName("replace_from") val replaceFrom: String? = null,
    @SerialName("chat_context") val chatContext: String? = null,
)

/** A photo or file sent with one message; [data] is base64. */
@Serializable
data class Attachment(val name: String, val mime: String, val data: String)

@Serializable
data class BotProfile(
    @SerialName("bot_name") val botName: String = "Alfred",
    val instructions: String = "",
)

sealed interface ChatEvent {
    data class Meta(val conversationId: String, val title: String) : ChatEvent
    data class Delta(val text: String) : ChatEvent
    data class Thought(val text: String) : ChatEvent
    data class Action(val item: ActionItem) : ChatEvent
    data class Done(val message: ChatMessage) : ChatEvent
    data class Failure(val detail: String) : ChatEvent
}

class ApiException(val code: Int, message: String) : Exception(message)

object Http {
    val json = Json { ignoreUnknownKeys = true }
    val jsonMedia = "application/json".toMediaType()
    private val client = OkHttpClient.Builder()
        .callTimeout(90, TimeUnit.SECONDS) // free hosting can take a while to wake up
        .addInterceptor { chain -> chain.proceed(Keys.addTo(ClientHints.decorate(chain.request()))) }
        .build()

    /** For streamed replies: no overall deadline, but fail if the stream goes quiet. */
    val streamClient: OkHttpClient = client.newBuilder()
        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    suspend fun execute(request: Request): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { it.code to (it.body?.string() ?: "") }
        } catch (e: IOException) {
            throw ApiException(0, "Network problem. Check the address and your connection, then try again.")
        }
    }
}

/** Encrypted storage, with everything cached in memory after the first read. */
class SessionStore(private val context: Context) {
    private val prefs by lazy {
        EncryptedSharedPreferences.create(
            context,
            "alfred_session",
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private var session: Session? = null
    private var sessionLoaded = false
    private var server: ServerConfig? = null
    private var serverLoaded = false

    @Synchronized
    fun load(): Session? {
        if (!sessionLoaded) {
            session = prefs.getString("session", null)?.let {
                runCatching { Http.json.decodeFromString<Session>(it) }.getOrNull()
            }
            sessionLoaded = true
        }
        return session
    }

    @Synchronized
    fun save(value: Session) {
        session = value
        sessionLoaded = true
        prefs.edit().putString("session", Http.json.encodeToString(value)).apply()
    }

    /** Signs out but keeps the server address. */
    @Synchronized
    fun clear() {
        session = null
        sessionLoaded = true
        prefs.edit().remove("session").apply()
    }

    @Synchronized
    fun loadServer(): ServerConfig? {
        if (!serverLoaded) {
            server = prefs.getString("server", null)?.let {
                runCatching { Http.json.decodeFromString<ServerConfig>(it) }.getOrNull()
            }
            serverLoaded = true
        }
        return server
    }

    @Synchronized
    fun saveServer(value: ServerConfig) {
        server = value
        serverLoaded = true
        prefs.edit().putString("server", Http.json.encodeToString(value)).apply()
    }

    /** Forgets the server and any sign-in tied to it. */
    @Synchronized
    fun clearServer() {
        server = null
        serverLoaded = true
        session = null
        sessionLoaded = true
        prefs.edit().remove("server").remove("session").apply()
    }

    fun getFlag(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

    fun setFlag(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }
}

object ServerSetup {
    /** Returns a clean https:// address without a trailing slash, or null if unusable. */
    fun normalize(input: String): String? {
        var u = input.trim().trimEnd('/')
        if (u.isEmpty()) return null
        if (!u.contains("://")) u = "https://$u"
        return if (u.startsWith("https://") && u.length > 8) u else null
    }

    /** Asks the user's backend for its public connection details. */
    suspend fun fetch(input: String): ServerConfig {
        val url = normalize(input)
            ?: throw ApiException(0, "Enter an https:// address, for example https://my-alfred.vercel.app")
        val (code, text) = Http.execute(Request.Builder().url("$url/config").get().build())
        if (code !in 200..299) {
            throw ApiException(code, "That address did not answer like an Alfred backend (HTTP $code).")
        }
        val o = try {
            Http.json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            throw ApiException(0, "That address did not answer like an Alfred backend.")
        }
        val supabaseUrl = o["supabase_url"]?.jsonPrimitive?.contentOrNull?.trimEnd('/')
        val anonKey = o["supabase_anon_key"]?.jsonPrimitive?.contentOrNull
        if (supabaseUrl.isNullOrBlank() || anonKey.isNullOrBlank() || !supabaseUrl.startsWith("https://")) {
            throw ApiException(0, "The server is missing its Supabase settings.")
        }
        return ServerConfig(url, supabaseUrl, anonKey)
    }
}

/** Talks to the user's Supabase Auth (GoTrue) over REST. */
class AuthRepository(private val store: SessionStore) {
    private fun server(): ServerConfig =
        store.loadServer() ?: throw ApiException(0, "No server configured")

    private fun post(path: String, body: String): Request {
        val s = server()
        return Request.Builder()
            .url("${s.supabaseUrl}$path")
            .header("apikey", s.supabaseAnonKey)
            .post(body.toRequestBody(Http.jsonMedia))
            .build()
    }

    private fun credentials(email: String, password: String) = buildJsonObject {
        put("email", email)
        put("password", password)
    }.toString()

    suspend fun signIn(email: String, password: String): Session {
        val (code, text) = Http.execute(post("/auth/v1/token?grant_type=password", credentials(email, password)))
        if (code !in 200..299) throw ApiException(code, errorMessage(text))
        return parse(text, email) ?: throw ApiException(code, "Unexpected response from sign-in")
    }

    /** Returns null when the project requires email confirmation before the first sign-in. */
    suspend fun signUp(email: String, password: String): Session? {
        // The server makes a ready-to-use account and refuses people who were not invited.
        val made = Http.execute(
            Request.Builder().url(server().backendUrl + "/signup").post(
                buildJsonObject {
                    put("email", email)
                    put("password", password)
                }.toString().toRequestBody(Http.jsonMedia),
            ).build(),
        )
        if (made.first in 200..299) return signIn(email, password)
        if (made.first != 404 && made.first != 501) {
            val why = runCatching { org.json.JSONObject(made.second).getString("detail") }.getOrDefault("Could not sign up.")
            throw ApiException(made.first, why)
        }
        val (code, text) = Http.execute(post("/auth/v1/signup", credentials(email, password)))
        if (code !in 200..299) throw ApiException(code, errorMessage(text))
        return parse(text, email)
    }

    suspend fun refresh(session: Session): Session {
        val body = buildJsonObject { put("refresh_token", session.refreshToken) }.toString()
        val (code, text) = Http.execute(post("/auth/v1/token?grant_type=refresh_token", body))
        if (code !in 200..299) throw ApiException(401, "Session expired. Please sign in again.")
        return parse(text, session.email) ?: throw ApiException(401, "Session expired. Please sign in again.")
    }

    private fun parse(text: String, fallbackEmail: String): Session? {
        val o = Http.json.parseToJsonElement(text).jsonObject
        val access = o["access_token"]?.jsonPrimitive?.contentOrNull ?: return null
        val refresh = o["refresh_token"]?.jsonPrimitive?.contentOrNull ?: ""
        val expiresIn = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
        val email = o["user"]?.jsonObject?.get("email")?.jsonPrimitive?.contentOrNull ?: fallbackEmail
        return Session(access, refresh, System.currentTimeMillis() / 1000 + expiresIn, email)
    }

    private fun errorMessage(text: String): String = runCatching {
        val o = Http.json.parseToJsonElement(text).jsonObject
        listOf("error_description", "msg", "message").firstNotNullOfOrNull { o[it]?.jsonPrimitive?.contentOrNull }
    }.getOrNull() ?: "Request failed"
}

/** Talks to the user's Alfred backend with their access token, refreshing it when needed. */
class BackendRepository(private val auth: AuthRepository, private val store: SessionStore) {
    private fun base(): String =
        (store.loadServer() ?: throw ApiException(401, "No server configured")).backendUrl

    private suspend fun validSession(): Session {
        var s = store.load() ?: throw ApiException(401, "Signed out")
        if (s.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
            s = auth.refresh(s)
            store.save(s)
        }
        return s
    }

    private suspend fun <T> call(
        path: String,
        method: String = "GET",
        body: String? = null,
        parse: (String) -> T,
    ): T {
        val s = validSession()
        val builder = Request.Builder()
            .url("${base()}$path")
            .header("Authorization", "Bearer ${s.accessToken}")
        val requestBody = (body ?: "").toRequestBody(Http.jsonMedia)
        when (method) {
            "POST" -> builder.post(requestBody)
            "PUT" -> builder.put(requestBody)
            "PATCH" -> builder.patch(requestBody)
            "DELETE" -> builder.delete()
            else -> builder.get()
        }
        val (code, text) = Http.execute(builder.build())
        if (code !in 200..299) throw ApiException(code, detail(text))
        return parse(text)
    }

    private fun detail(text: String): String = runCatching {
        Http.json.parseToJsonElement(text).jsonObject["detail"]?.jsonPrimitive?.contentOrNull
    }.getOrNull() ?: "Request failed"

    /** Wakes the serverless backend so the first message is not slow. Failures are ignored. */
    suspend fun warmUp() {
        try {
            Http.execute(Request.Builder().url("${base()}/health").get().build())
        } catch (e: Exception) {
            // best effort only
        }
    }

    suspend fun conversations(): List<ConversationSummary> =
        call("/conversations") { Http.json.decodeFromString(it) }

    suspend fun messages(conversationId: String): List<ChatMessage> =
        call("/conversations/$conversationId/messages") { Http.json.decodeFromString(it) }

    /** Permanently deletes the chat, its messages and its logged actions from the database. */
    suspend fun deleteConversation(id: String) {
        call("/conversations/$id", "DELETE") { }
    }

    /** Permanently deletes every chat of this account from the database. */
    suspend fun deleteAllConversations() {
        call("/conversations", "DELETE") { }
    }

    suspend fun renameConversation(id: String, title: String) {
        val body = buildJsonObject { put("title", title) }.toString()
        call("/conversations/$id", "PATCH", body) { }
    }

    suspend fun profile(): BotProfile = call("/profile") { Http.json.decodeFromString(it) }

    suspend fun saveProfile(profile: BotProfile): BotProfile =
        call("/profile", "PUT", Http.json.encodeToString(profile)) { Http.json.decodeFromString(it) }

    suspend fun decide(actionId: String, status: String) {
        val body = buildJsonObject { put("status", status) }.toString()
        call("/actions/$actionId/decision", "POST", body) { }
    }

    /** Follow-up questions written for this exchange. */
    suspend fun suggest(question: String, answer: String): List<String> {
        val body = buildJsonObject {
            put("question", question.take(4000))
            put("answer", answer.take(8000))
        }.toString()
        return call("/suggest", "POST", body) { text ->
            Http.json.parseToJsonElement(text).jsonObject["suggestions"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        }
    }

    @Volatile private var streaming: okhttp3.Call? = null

    /** Cuts the reply that is arriving. */
    fun stop() {
        streaming?.cancel()
    }

    /** Streams the reply as it is generated. */
    fun chatStream(
        conversationId: String?,
        message: String,
        clientTime: String,
        timezone: String,
        attachment: Attachment? = null,
        replaceFrom: String? = null,
    ): Flow<ChatEvent> = flow {
        // Simple phone commands are done here, so they are instant and work without internet.
        val instant = if (attachment == null && replaceFrom == null) InstantCommands.reply(message) ?: ChatMemory.app?.let { Memories.reply(it, message) ?: MediaMemory.reply(it, message) }
        else null
        if (instant != null) {
            emit(ChatEvent.Delta(instant))
            emit(ChatEvent.Done(ChatMessage(role = "assistant", content = instant)))
            return@flow
        }
        val s = validSession()
        val body = Http.json.encodeToString(ChatRequest(
            conversationId, message, clientTime, timezone, attachment, replaceFrom,
            ChatMemory.app?.let { ChatMemory.context(it, message) }?.ifEmpty { null },
        ))
        val request = Request.Builder()
            .url("${base()}/chat")
            .header("Authorization", "Bearer ${s.accessToken}")
            .header("Accept", "text/event-stream")
            .post(body.toRequestBody(Http.jsonMedia))
            .build()
        // Switching between mobile networks leaves a few seconds with none: wait and send then.
        var opened: okhttp3.Response? = null
        var attempt = 0
        while (opened == null) {
            try {
                opened = Http.streamClient.newCall(request).also { streaming = it }.execute()
            } catch (e: IOException) {
                // Only retried when it never left the phone, so nothing is ever done twice.
                val neverSent = e is java.net.UnknownHostException || e is java.net.ConnectException
                if (!neverSent) throw ApiException(0, "Network problem. Check your connection and try again.")
                if (++attempt > 10) throw ApiException(-1, "No network. Your message was not sent.")
                kotlinx.coroutines.delay(1500)
            }
        }
        val response = opened!!
        response.use { r ->
            if (!r.isSuccessful) throw ApiException(r.code, detail(r.body?.string() ?: ""))
            val source = r.body?.source() ?: throw ApiException(0, "Empty response from server")
            var event = ""
            val data = StringBuilder()
            while (true) {
                val line: String? = try {
                    source.readUtf8Line()
                } catch (e: IOException) {
                    throw ApiException(0, "Connection lost while Alfred was replying.")
                }
                if (line == null) break
                when {
                    line.startsWith("event:") -> event = line.substring(6).trim()
                    line.startsWith("data:") -> data.append(line.substring(5).trimStart())
                    line.isEmpty() -> {
                        if (event.isNotEmpty()) {
                            val parsed = parseEvent(event, data.toString())
                            if (parsed != null) emit(parsed)
                        }
                        event = ""
                        data.setLength(0)
                    }
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun parseEvent(name: String, data: String): ChatEvent? = try {
        val o = Http.json.parseToJsonElement(data).jsonObject
        when (name) {
            "meta" -> ChatEvent.Meta(
                o["conversation_id"]!!.jsonPrimitive.content,
                o["title"]?.jsonPrimitive?.contentOrNull ?: "Chat",
            )
            "thought" -> ChatEvent.Thought(o["text"]?.jsonPrimitive?.contentOrNull ?: "")
            "status" -> ChatEvent.Thought((o["text"]?.jsonPrimitive?.contentOrNull ?: "") + "\n")
            "delta" -> ChatEvent.Delta(o["text"]?.jsonPrimitive?.contentOrNull ?: "")
            "action" -> ChatEvent.Action(Http.json.decodeFromJsonElement<ActionItem>(o))
            "done" -> ChatEvent.Done(Http.json.decodeFromJsonElement<ChatMessage>(o["message"]!!))
            "error" -> ChatEvent.Failure(o["detail"]?.jsonPrimitive?.contentOrNull ?: "Something went wrong")
            else -> null // includes "status" (search progress), which the app does not show yet
        }
    } catch (e: Exception) {
        null
    }
}
