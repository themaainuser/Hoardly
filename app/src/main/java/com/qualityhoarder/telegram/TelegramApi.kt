package com.qualityhoarder.telegram

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A Bot API error. [description] and the message never contain the bot token. */
class TelegramException(
    val code: Int,
    val description: String,
    val retryAfterSec: Int?,
) : IOException(description)

interface TelegramApi {
    suspend fun getMe(): TgUser
    suspend fun getUpdates(offset: Long?, timeoutSec: Int, allowed: List<String>): List<TgUpdate>
    suspend fun sendDocument(
        chatId: Long, file: File, fileName: String, replyTo: Long? = null, silent: Boolean = false,
    ): TgMessage

    suspend fun sendVideo(
        chatId: Long, file: File, caption: String, replyTo: Long?,
        keyboard: List<List<InlineButton>>?, width: Int?, height: Int?, durationSec: Int?,
    ): TgMessage

    suspend fun sendMessage(
        chatId: Long, text: String, html: Boolean, replyTo: Long?,
        keyboard: List<List<InlineButton>>? = null,
    ): TgMessage

    suspend fun editMessageText(chatId: Long, messageId: Long, text: String, html: Boolean): TgMessage
    suspend fun editMessageDocument(chatId: Long, messageId: Long, file: File, fileName: String): TgMessage
    suspend fun answerCallbackQuery(id: String, text: String? = null)
    suspend fun pinChatMessage(chatId: Long, messageId: Long)
    suspend fun getChat(chatId: Long): TgChat
    suspend fun downloadFile(fileId: String, dest: File, maxBytes: Long = 20L * 1024 * 1024): File
}

class HttpTelegramApi(
    private val token: String,
    private val client: OkHttpClient,
    private val baseUrl: HttpUrl = "https://api.telegram.org".toHttpUrl(),
) : TelegramApi {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * Long polls must outlive the server-side wait, so they get their own read timeout. A poll is
     * safe to repeat (the offset decides what comes back), so it may reconnect silently even when
     * [client] is set never to re-send a post.
     */
    private val pollClient: OkHttpClient =
        client.newBuilder().readTimeout(70, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()

    /** Uploads of up to 50 MB on a slow link need generous timeouts. */
    private val uploadClient: OkHttpClient =
        client.newBuilder().writeTimeout(5, TimeUnit.MINUTES).readTimeout(5, TimeUnit.MINUTES).build()

    override suspend fun getMe(): TgUser = call("getMe", FormBody.Builder().build(), TgUser.serializer())

    override suspend fun getUpdates(offset: Long?, timeoutSec: Int, allowed: List<String>): List<TgUpdate> {
        val form = FormBody.Builder()
        if (offset != null) form.add("offset", offset.toString())
        form.add("timeout", timeoutSec.toString())
        form.add("allowed_updates", buildJsonArray { allowed.forEach { add(JsonPrimitive(it)) } }.toString())
        return call("getUpdates", form.build(), ListSerializer(TgUpdate.serializer()), pollClient)
    }

    override suspend fun sendDocument(
        chatId: Long, file: File, fileName: String, replyTo: Long?, silent: Boolean,
    ): TgMessage {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
        replyTo?.let { body.addFormDataPart("reply_parameters", replyParameters(it)) }
        if (silent) body.addFormDataPart("disable_notification", "true")
        body.addFormDataPart("document", fileName, file.asRequestBody(OCTET))
        return call("sendDocument", body.build(), TgMessage.serializer(), uploadClient)
    }

    override suspend fun sendVideo(
        chatId: Long, file: File, caption: String, replyTo: Long?,
        keyboard: List<List<InlineButton>>?, width: Int?, height: Int?, durationSec: Int?,
    ): TgMessage {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
            .addFormDataPart("caption", caption)
            .addFormDataPart("supports_streaming", "true")
        replyTo?.let { body.addFormDataPart("reply_parameters", replyParameters(it)) }
        keyboard?.let { body.addFormDataPart("reply_markup", keyboardJson(it)) }
        width?.let { body.addFormDataPart("width", it.toString()) }
        height?.let { body.addFormDataPart("height", it.toString()) }
        durationSec?.let { body.addFormDataPart("duration", it.toString()) }
        body.addFormDataPart("video", file.name, file.asRequestBody(VIDEO))
        return call("sendVideo", body.build(), TgMessage.serializer(), uploadClient)
    }

    override suspend fun sendMessage(
        chatId: Long, text: String, html: Boolean, replyTo: Long?, keyboard: List<List<InlineButton>>?,
    ): TgMessage {
        val form = FormBody.Builder().add("chat_id", chatId.toString()).add("text", text)
        if (html) form.add("parse_mode", "HTML")
        replyTo?.let { form.add("reply_parameters", replyParameters(it)) }
        keyboard?.let { form.add("reply_markup", keyboardJson(it)) }
        return call("sendMessage", form.build(), TgMessage.serializer())
    }

    override suspend fun editMessageText(chatId: Long, messageId: Long, text: String, html: Boolean): TgMessage {
        val form = FormBody.Builder()
            .add("chat_id", chatId.toString())
            .add("message_id", messageId.toString())
            .add("text", text)
        if (html) form.add("parse_mode", "HTML")
        return call("editMessageText", form.build(), TgMessage.serializer())
    }

    override suspend fun editMessageDocument(
        chatId: Long, messageId: Long, file: File, fileName: String,
    ): TgMessage {
        val media = buildJsonObject {
            put("type", "document")
            put("media", "attach://file")
        }.toString()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
            .addFormDataPart("message_id", messageId.toString())
            .addFormDataPart("media", media)
            .addFormDataPart("file", fileName, file.asRequestBody(OCTET))
            .build()
        return call("editMessageMedia", body, TgMessage.serializer(), uploadClient)
    }

    override suspend fun answerCallbackQuery(id: String, text: String?) {
        val form = FormBody.Builder().add("callback_query_id", id)
        text?.let { form.add("text", it) }
        call("answerCallbackQuery", form.build(), Boolean.serializer())
    }

    override suspend fun pinChatMessage(chatId: Long, messageId: Long) {
        val form = FormBody.Builder()
            .add("chat_id", chatId.toString())
            .add("message_id", messageId.toString())
            .add("disable_notification", "true")
        call("pinChatMessage", form.build(), Boolean.serializer())
    }

    override suspend fun getChat(chatId: Long): TgChat =
        call("getChat", FormBody.Builder().add("chat_id", chatId.toString()).build(), TgChat.serializer())

    override suspend fun downloadFile(fileId: String, dest: File, maxBytes: Long): File {
        val info = call("getFile", FormBody.Builder().add("file_id", fileId).build(), TgFile.serializer())
        val size = info.fileSize
        if (size != null && size > maxBytes) {
            throw IOException("Telegram file is too big to download ($size bytes, limit $maxBytes)")
        }
        val path = info.filePath ?: throw IOException("Telegram returned no file_path")
        val url = baseUrl.newBuilder().addPathSegment("file").addPathSegment("bot$token").build()
            .newBuilder().addPathSegments(path).build()
        val req = Request.Builder().url(url).get().build()
        try {
            withContext(Dispatchers.IO) {
                val resp = clientOrThrow { client.newCall(req).await() }
                resp.use { r ->
                    if (!r.isSuccessful) throw IOException("Telegram file download failed (HTTP ${r.code})")
                    val src = r.body?.byteStream() ?: throw IOException("Telegram file download had no body")
                    dest.outputStream().use { outStream ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val read = src.read(buf)
                            if (read < 0) break
                            total += read
                            if (total > maxBytes) {
                                throw IOException("Telegram file is too big to download (over $maxBytes bytes)")
                            }
                            outStream.write(buf, 0, read)
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            dest.delete()
            throw e
        }
        return dest
    }

    // ---- plumbing ----

    private suspend fun <T> call(
        method: String,
        body: RequestBody,
        serializer: KSerializer<T>,
        http: OkHttpClient = client,
    ): T = withContext(Dispatchers.IO) {
        val url = baseUrl.newBuilder().addPathSegment("bot$token").addPathSegment(method).build()
        val req = Request.Builder().url(url).post(body).build()
        val resp = clientOrThrow { http.newCall(req).await() }
        resp.use { r ->
            val text = try {
                r.body?.string().orEmpty()
            } catch (e: IOException) {
                throw IOException("Telegram $method failed reading response (${e.javaClass.simpleName})")
            }
            parse(method, r.code, text, serializer)
        }
    }

    private fun <T> parse(method: String, httpCode: Int, text: String, serializer: KSerializer<T>): T {
        val root: JsonObject = try {
            json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            throw TelegramException(httpCode, "Telegram $method returned an unreadable response (HTTP $httpCode)", null)
        }
        val ok = root["ok"]?.jsonPrimitive?.contentOrNull == "true"
        if (!ok) {
            val code = root["error_code"]?.jsonPrimitive?.intOrNull ?: httpCode
            val desc = redact(root["description"]?.jsonPrimitive?.contentOrNull ?: "Telegram error")
            val retry = (root["parameters"] as? JsonObject)?.get("retry_after")?.jsonPrimitive?.intOrNull
            throw TelegramException(code, desc, retry)
        }
        val result = root["result"] ?: throw TelegramException(httpCode, "Telegram $method returned no result", null)
        return try {
            json.decodeFromJsonElement(serializer, result)
        } catch (e: SerializationException) {
            throw TelegramException(httpCode, "Telegram $method returned an unexpected result", null)
        }
    }

    /** OkHttp exceptions can carry the request URL, which holds the token: replace them. */
    private suspend fun <R> clientOrThrow(block: suspend () -> R): R = try {
        block()
    } catch (e: IOException) {
        throw IOException("Telegram request failed (${e.javaClass.simpleName})")
    }

    private fun redact(s: String) = s.replace(token, "<token>")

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

    /** A reply still posts when the owner has deleted the message it answers. */
    private fun replyParameters(id: Long) = buildJsonObject {
        put("message_id", id)
        put("allow_sending_without_reply", true)
    }.toString()

    private fun keyboardJson(kb: List<List<InlineButton>>): String = buildJsonObject {
        put("inline_keyboard", JsonArray(kb.map { row ->
            JsonArray(row.map { b ->
                buildJsonObject {
                    put("text", b.text)
                    put("callback_data", b.callbackData)
                }
            })
        }))
    }.toString()

    private companion object {
        val OCTET = "application/octet-stream".toMediaType()
        val VIDEO = "video/mp4".toMediaType()
    }
}
