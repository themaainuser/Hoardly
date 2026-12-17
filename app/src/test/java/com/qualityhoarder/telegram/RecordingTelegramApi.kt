package com.qualityhoarder.telegram

import java.io.File
import java.io.IOException

/**
 * A [TelegramApi] that records the bot's posts, edits, callback answers and downloads. Each call
 * runs its hook first, so a test can make it throw. New messages get ids from [nextMessageId] up.
 */
class RecordingTelegramApi : TelegramApi {
    data class Sent(
        val chatId: Long,
        val text: String,
        val html: Boolean,
        val replyTo: Long?,
        val keyboard: List<List<InlineButton>>?,
        val messageId: Long,
    )

    data class Edit(val chatId: Long, val messageId: Long, val text: String, val html: Boolean)

    val sent = mutableListOf<Sent>()
    val edits = mutableListOf<Edit>()
    val answers = mutableListOf<Pair<String, String?>>()
    val downloads = mutableListOf<String>()
    /** Every call in order, e.g. "answer:cb-1", "send:…", "edit:5", "download:id". */
    val events = mutableListOf<String>()

    var nextMessageId = 900L
    var onSend: (text: String, html: Boolean) -> Unit = { _, _ -> }
    var onEdit: (text: String, html: Boolean) -> Unit = { _, _ -> }
    var onAnswer: (id: String) -> Unit = {}
    /** The bytes `downloadFile` writes, by file id. An unknown id throws an IOException. */
    val files = mutableMapOf<String, ByteArray>()

    override suspend fun sendMessage(
        chatId: Long, text: String, html: Boolean, replyTo: Long?, keyboard: List<List<InlineButton>>?,
    ): TgMessage {
        onSend(text, html)
        val id = nextMessageId++
        sent += Sent(chatId, text, html, replyTo, keyboard, id)
        events += "send:$text"
        return TgMessage(id, TgChat(chatId, "channel"), 1L, text = text)
    }

    override suspend fun editMessageText(chatId: Long, messageId: Long, text: String, html: Boolean): TgMessage {
        onEdit(text, html)
        edits += Edit(chatId, messageId, text, html)
        events += "edit:$messageId"
        return TgMessage(messageId, TgChat(chatId, "channel"), 1L, text = text)
    }

    override suspend fun answerCallbackQuery(id: String, text: String?) {
        onAnswer(id)
        answers += id to text
        events += "answer:$id"
    }

    override suspend fun downloadFile(fileId: String, dest: File, maxBytes: Long): File {
        downloads += fileId
        events += "download:$fileId"
        val bytes = files[fileId] ?: throw IOException("Telegram file download failed (HTTP 400)")
        dest.parentFile?.mkdirs()
        dest.writeBytes(bytes)
        return dest
    }

    override suspend fun getMe(): TgUser = unsupported()
    override suspend fun getUpdates(offset: Long?, timeoutSec: Int, allowed: List<String>): List<TgUpdate> =
        unsupported()
    override suspend fun sendDocument(chatId: Long, file: File, fileName: String, replyTo: Long?, silent: Boolean): TgMessage =
        unsupported()
    override suspend fun sendVideo(
        chatId: Long, file: File, caption: String, replyTo: Long?,
        keyboard: List<List<InlineButton>>?, width: Int?, height: Int?, durationSec: Int?,
    ): TgMessage = unsupported()
    override suspend fun editMessageDocument(chatId: Long, messageId: Long, file: File, fileName: String): TgMessage =
        unsupported()
    override suspend fun pinChatMessage(chatId: Long, messageId: Long) = unsupported()
    override suspend fun getChat(chatId: Long): TgChat = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException("not scripted")
}
