package com.qualityhoarder.analysis

import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Calls `openai/gpt-6.3-astra` through OpenRouter's Chat Completions API. The key goes only in the
 * `Authorization` header to [baseUrl]; it is never logged and never put in an exception, and
 * neither is the server's response text. Errors are [ModelException]s.
 */
class OpenRouterClient(
    rawKey: String,
    private val client: OkHttpClient = defaultHttpClient(),
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL,
) : VisionModel {
    private val key = rawKey.trim()

    override suspend fun analyze(prompt: String, frames: List<ByteArray>, wav: ByteArray?): ModelResult =
        complete(prompt, frames, wav)

    override suspend fun refine(prompt: String): ModelResult = complete(prompt, emptyList(), null)

    private suspend fun complete(prompt: String, frames: List<ByteArray>, wav: ByteArray?): ModelResult =
        withContext(Dispatchers.IO) {
            if (key.isEmpty()) throw ModelException(ModelErrorKind.KEY_REJECTED)
            val request = try {
                Request.Builder()
                    .url(baseUrl.newBuilder().addPathSegments("api/v1/chat/completions").build())
                    .header("Authorization", "Bearer $key")
                    .header("X-Title", "QualityHoarder")
                    .post(requestJson(prompt, frames, wav).toRequestBody(JSON))
                    .build()
            } catch (e: IllegalArgumentException) {
                // A character that can't go in a header can't be part of a real key.
                throw ModelException(ModelErrorKind.KEY_REJECTED)
            }
            val (code, text) = try {
                client.newCall(request).await().use { r -> r.code to r.body?.string().orEmpty() }
            } catch (e: IOException) {
                throw ModelException(ModelErrorKind.NETWORK)
            }
            parse(code, text)
        }

    private fun requestJson(prompt: String, frames: List<ByteArray>, wav: ByteArray?): String = buildJsonObject {
        put("model", MODEL)
        put("max_tokens", MAX_TOKENS)
        putJsonArray("messages") {
            addJsonObject {
                put("role", "system")
                put("content", AnalysisPrompt.SYSTEM)
            }
            addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "text")
                        put("text", prompt)
                    }
                    for (frame in frames) addJsonObject {
                        put("type", "image_url")
                        putJsonObject("image_url") { put("url", "data:image/jpeg;base64," + b64(frame)) }
                    }
                    if (wav != null) addJsonObject {
                        put("type", "input_audio")
                        putJsonObject("input_audio") {
                            put("data", b64(wav))
                            put("format", "wav")
                        }
                    }
                }
            }
        }
    }.toString()

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    companion object {
        const val MODEL = "openai/gpt-6.3-astra"
        /** Generous, because a reasoning model's hidden reasoning counts against it too (R13r-9). */
        const val MAX_TOKENS = 16000
        val DEFAULT_BASE_URL: HttpUrl = "https://openrouter.ai/".toHttpUrl()
        private val JSON = "application/json".toMediaType()
        private val parser = Json { ignoreUnknownKeys = true }

        /** No logging interceptor (the key is in a header), and a failed call is never re-sent silently. */
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()

        /** Maps an HTTP answer to a result, or throws a [ModelException]. */
        internal fun parse(httpCode: Int, text: String): ModelResult {
            val root = try {
                parser.parseToJsonElement(text) as? JsonObject
            } catch (e: Exception) {
                null
            }
            // OpenRouter can report an error inside a 200 body too.
            val bodyCode = ((root?.get("error") as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull
            val status = if (httpCode in 200..299) bodyCode ?: httpCode else httpCode
            kindFor(status)?.let { throw ModelException(it) }

            val choice = (root?.get("choices") as? JsonArray)?.firstOrNull() as? JsonObject
            val message = choice?.get("message") as? JsonObject
            val content = contentText(message?.get("content"))
            // Read before an empty answer throws: the model may have run (and been billed) anyway.
            val cost = ((root?.get("usage") as? JsonObject)?.get("cost") as? JsonPrimitive)?.doubleOrNull
            if (content.isNullOrBlank()) throw ModelException(ModelErrorKind.EMPTY, cost)
            val finish = (choice?.get("finish_reason") as? JsonPrimitive)?.contentOrNull
            return ModelResult(content, cost, truncated = finish == "length")
        }

        private fun kindFor(status: Int): ModelErrorKind? = when {
            status in 200..299 -> null
            status == 401 -> ModelErrorKind.KEY_REJECTED
            status == 402 -> ModelErrorKind.NO_CREDITS
            status == 408 || status == 429 || status >= 500 -> ModelErrorKind.BUSY
            else -> ModelErrorKind.REFUSED
        }

        /** A plain string, or the text parts of a content array joined. */
        private fun contentText(e: JsonElement?): String? = when (e) {
            is JsonPrimitive -> if (e.isString) e.content else null
            is JsonArray -> e.mapNotNull { part ->
                ((part as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
            }.joinToString("")
            else -> null
        }
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}
