package com.qualityhoarder.ui.setup

import com.qualityhoarder.core.InstagramSession
import com.qualityhoarder.link.InstagramHeadersInterceptor
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

enum class KeyCheck { VALID, REJECTED, UNKNOWN }

/**
 * Checks an OpenRouter key (analysis runs GPT-6.3 Astra through OpenRouter) with OpenRouter's
 * key-check endpoint, `GET /api/v1/key`: 200 is valid, 401 rejected, anything else or a network
 * error unknown. The key is never logged or put in an error.
 */
class OpenRouterKeyChecker(
    private val client: OkHttpClient,
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL,
) {
    companion object {
        val DEFAULT_BASE_URL: HttpUrl = "https://openrouter.ai/".toHttpUrl()
    }

    suspend fun check(rawKey: String): KeyCheck = withContext(Dispatchers.IO) {
        val key = rawKey.trim()
        if (key.isEmpty()) return@withContext KeyCheck.REJECTED
        val request = try {
            Request.Builder()
                .url(baseUrl.newBuilder().addPathSegments("api/v1/key").build())
                .header("Authorization", "Bearer $key")
                .get()
                .build()
        } catch (e: IllegalArgumentException) {
            // Characters that can't go in a header can't be part of a real key.
            return@withContext KeyCheck.REJECTED
        }
        try {
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> KeyCheck.VALID
                    401 -> KeyCheck.REJECTED
                    else -> KeyCheck.UNKNOWN
                }
            }
        } catch (e: IOException) {
            KeyCheck.UNKNOWN
        }
    }
}

/** Best effort: the logged-in account's username, or null on any failure. */
class InstagramUsernameLookup(
    private val client: OkHttpClient,
    private val baseUrl: HttpUrl = INSTAGRAM,
) {
    suspend fun username(userId: String): String? = withContext(Dispatchers.IO) {
        try {
            val url = baseUrl.newBuilder()
                .addPathSegments("api/v1/users").addPathSegment(userId).addPathSegment("info").addPathSegment("")
                .build()
            val request = Request.Builder().url(url).header("X-IG-App-ID", IG_APP_ID).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else parseUsername(response.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            // Network errors, odd ids and odd responses all mean "unknown" (no suspension here, so no cancellation).
            null
        }
    }

    companion object {
        private const val IG_APP_ID = "936619743392459"
        private val INSTAGRAM = "https://www.instagram.com/".toHttpUrl()
        private val json = Json { ignoreUnknownKeys = true }

        /** The desktop UA, and the session cookies on Instagram hosts only. */
        fun forSession(
            session: InstagramSession,
            baseUrl: HttpUrl = INSTAGRAM,
            isInstagramUrl: ((HttpUrl) -> Boolean)? = null,
        ): InstagramUsernameLookup {
            val interceptor = if (isInstagramUrl == null) {
                InstagramHeadersInterceptor({ session })
            } else {
                InstagramHeadersInterceptor({ session }, isInstagramUrl)
            }
            val client = OkHttpClient.Builder().addNetworkInterceptor(interceptor).build()
            return InstagramUsernameLookup(client, baseUrl)
        }

        internal fun parseUsername(body: String): String? = try {
            val root = json.parseToJsonElement(body) as? JsonObject
            val name = (root?.get("user") as? JsonObject)?.get("username")?.jsonPrimitive?.contentOrNull
            name?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }
}
