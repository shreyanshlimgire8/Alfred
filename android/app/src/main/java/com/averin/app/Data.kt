package com.averin.app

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
    @SerialName("bot_name") val botName: String = "Averin",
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
            throw ApiException(0, "Network problem. Check your connection and try again.")
        }
    }
}

class SessionStore(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "averin_session",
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

    fun clear() {
        prefs.edit().clear().apply()
    }
}

/** Talks to Supabase Auth (GoTrue) over REST. */
class AuthRepository {
    private val base = BuildConfig.SUPABASE_URL.trimEnd('/')

    private fun post(path: String, body: String): Request =
        Request.Builder()
            .url("$base$path")
            .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .post(body.toRequestBody(Http.jsonMedia))
            .build()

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

/** Talks to the Averin backend with the user's access token, refreshing it when needed. */
class BackendRepository(private val auth: AuthRepository, private val store: SessionStore) {
    private val base = BuildConfig.BACKEND_URL.trimEnd('/')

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
            .url("$base$path")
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
