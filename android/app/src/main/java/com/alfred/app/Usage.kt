package com.alfred.app

import android.content.Context
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

class UsageRow(val model: String, val at: Instant, val input: Int, val output: Int, val status: Int)

/** Reads the last week of Gemini requests from the user's own Supabase table. No AI calls are made. */
object Usage {
    /** Null if it could not be loaded. */
    suspend fun load(context: Context): List<UsageRow>? {
        return try {
            val store = SessionStore(context)
            val server = store.loadServer() ?: return null
            var session = store.load() ?: return null
            if (session.expiresAtEpochSec - 60 < System.currentTimeMillis() / 1000) {
                session = AuthRepository(store).refresh(session)
                store.save(session)
            }
            val since = Instant.now().minus(7, ChronoUnit.DAYS)
            val request = Request.Builder()
                .url(
                    "${server.supabaseUrl}/rest/v1/ai_usage?select=model,created_at,input_tokens,output_tokens,status" +
                        "&created_at=gte.$since&order=created_at.desc&limit=1000",
                )
                .header("apikey", server.supabaseAnonKey)
                .header("Authorization", "Bearer ${session.accessToken}")
                .build()
            val (code, text) = Http.execute(request)
            if (code !in 200..299) return null
            Http.json.parseToJsonElement(text).jsonArray.map { element ->
                val o = element.jsonObject
                UsageRow(
                    o["model"]?.jsonPrimitive?.contentOrNull ?: "unknown",
                    OffsetDateTime.parse(o["created_at"]?.jsonPrimitive?.contentOrNull).toInstant(),
                    o["input_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
                    o["output_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
                    o["status"]?.jsonPrimitive?.intOrNull ?: 200,
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}
