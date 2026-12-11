package com.alfred.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

@Serializable
data class ChatMessage(
    val id: String = "",
    val role: String,
    val content: String,
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class ChatRequest(
    @SerialName("conversation_id") val conversationId: String? = null,
    val message: String,
)

@Serializable
data class ChatResponse(
    @SerialName("conversation_id") val conversationId: String,
    val title: String,
    val message: ChatMessage,
)

@Serializable
data class BotProfile(
    @SerialName("bot_name") val botName: String = "Alfred",
    val instructions: String = "",
)

class ApiException(val code: Int, message: String) : Exception(message)

object Http {
    val json = Json { ignoreUnknownKeys = true }
    val jsonMedia = "application/json".toMediaType()
    private val client = OkHttpClient.Builder()
        .callTimeout(90, TimeUnit.SECONDS) // free hosting can take a while to wake up
        .build()

    suspend fun execute(request: Request): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { it.code to (it.body?.string() ?: "") }
        } catch (e: java.io.IOException) {
            throw ApiException(0, "Network problem. Check the address and your connection, then try again.")
        }
    }
}

class SessionStore(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "alfred_session",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun load(): Session? = prefs.getString("session", null)?.let {
        runCatching { Http.json.decodeFromString<Session>(it) }.getOrNull()
    }

    fun save(session: Session) {
        prefs.edit().putString("session", Http.json.encodeToString(session)).apply()
    }

    /** Signs out but keeps the server address. */
    fun clear() {
        prefs.edit().remove("session").apply()
    }

    fun loadServer(): ServerConfig? = prefs.getString("server", null)?.let {
        runCatching { Http.json.decodeFromString<ServerConfig>(it) }.getOrNull()
    }

    fun saveServer(server: ServerConfig) {
        prefs.edit().putString("server", Http.json.encodeToString(server)).apply()
    }

    /** Forgets the server and any sign-in tied to it. */
    fun clearServer() {
        prefs.edit().remove("server").remove("session").apply()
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
            else -> builder.get()
        }
        val (code, text) = Http.execute(builder.build())
        if (code !in 200..299) throw ApiException(code, detail(text))
        return parse(text)
    }

    private fun detail(text: String): String = runCatching {
        Http.json.parseToJsonElement(text).jsonObject["detail"]?.jsonPrimitive?.contentOrNull
    }.getOrNull() ?: "Request failed"

    suspend fun conversations(): List<ConversationSummary> =
        call("/conversations") { Http.json.decodeFromString(it) }

    suspend fun messages(conversationId: String): List<ChatMessage> =
        call("/conversations/$conversationId/messages") { Http.json.decodeFromString(it) }

    suspend fun chat(conversationId: String?, message: String): ChatResponse =
        call("/chat", "POST", Http.json.encodeToString(ChatRequest(conversationId, message))) {
            Http.json.decodeFromString(it)
        }

    suspend fun profile(): BotProfile = call("/profile") { Http.json.decodeFromString(it) }

    suspend fun saveProfile(profile: BotProfile): BotProfile =
        call("/profile", "PUT", Http.json.encodeToString(profile)) { Http.json.decodeFromString(it) }
}
