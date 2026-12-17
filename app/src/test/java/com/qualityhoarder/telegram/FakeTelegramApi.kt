package com.qualityhoarder.telegram

import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * A scripted [TelegramApi] for polling tests. Each `getUpdates` call takes the next queued response:
 * a list of updates, or a [Throwable] to throw. When the queue is empty it throws a
 * [CancellationException], which every polling loop rethrows, so a test's loop ends there.
 */
class FakeTelegramApi : TelegramApi {
    data class Poll(val offset: Long?, val timeoutSec: Int, val allowed: List<String>)

    val polls = mutableListOf<Poll>()
    val answered = mutableListOf<Pair<String, String?>>()
    private val responses = ArrayDeque<Any>()

    /** Optional hook, e.g. for an event log shared with other fakes. */
    var onAnswer: (String) -> Unit = {}

    fun enqueue(updates: List<TgUpdate>) = responses.addLast(updates)
    fun enqueueError(e: Throwable) = responses.addLast(e)

    override suspend fun getUpdates(offset: Long?, timeoutSec: Int, allowed: List<String>): List<TgUpdate> {
        polls += Poll(offset, timeoutSec, allowed)
        val next = responses.removeFirstOrNull() ?: throw CancellationException("script finished")
        if (next is Throwable) throw next
        @Suppress("UNCHECKED_CAST")
        return next as List<TgUpdate>
    }

    override suspend fun answerCallbackQuery(id: String, text: String?) {
        answered += id to text
        onAnswer(id)
    }

    override suspend fun getMe(): TgUser = unsupported()
    override suspend fun sendDocument(chatId: Long, file: File, fileName: String, replyTo: Long?, silent: Boolean): TgMessage =
        unsupported()
    override suspend fun sendVideo(
        chatId: Long, file: File, caption: String, replyTo: Long?,
        keyboard: List<List<InlineButton>>?, width: Int?, height: Int?, durationSec: Int?,
    ): TgMessage = unsupported()
    override suspend fun sendMessage(
        chatId: Long, text: String, html: Boolean, replyTo: Long?, keyboard: List<List<InlineButton>>?,
    ): TgMessage = unsupported()
    override suspend fun editMessageText(chatId: Long, messageId: Long, text: String, html: Boolean): TgMessage =
        unsupported()
    override suspend fun editMessageDocument(chatId: Long, messageId: Long, file: File, fileName: String): TgMessage =
        unsupported()
    override suspend fun pinChatMessage(chatId: Long, messageId: Long) = unsupported()
    override suspend fun getChat(chatId: Long): TgChat = unsupported()
    override suspend fun downloadFile(fileId: String, dest: File, maxBytes: Long): File = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException("not scripted")
}
