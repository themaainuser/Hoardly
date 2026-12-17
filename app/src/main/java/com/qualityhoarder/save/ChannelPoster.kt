package com.qualityhoarder.save

import com.qualityhoarder.telegram.InlineButton
import com.qualityhoarder.telegram.TelegramApi
import java.io.File

/** A channel post: its message id and, for media posts, the Telegram file id. */
data class Posted(val messageId: Long, val fileId: String?)

/** Posts a save's messages to the channel. */
interface ChannelPoster {
    suspend fun postJson(file: File, fileName: String): Posted

    suspend fun postVideo(
        file: File, caption: String, replyTo: Long, saveId: String, width: Int?, height: Int?, durationSec: Int?,
    ): Posted

    suspend fun postTextWithButton(text: String, replyTo: Long, saveId: String): Posted
}

class TelegramChannelPoster(private val api: TelegramApi, private val channelId: Long) : ChannelPoster {

    override suspend fun postJson(file: File, fileName: String): Posted {
        val m = api.sendDocument(channelId, file, fileName)
        return Posted(m.messageId, m.document?.fileId)
    }

    override suspend fun postVideo(
        file: File, caption: String, replyTo: Long, saveId: String, width: Int?, height: Int?, durationSec: Int?,
    ): Posted {
        val m = api.sendVideo(channelId, file, caption, replyTo, analyzeKeyboard(saveId), width, height, durationSec)
        // Telegram can store an unusual file as a document; its file id still lets the bot fetch it back.
        return Posted(m.messageId, m.video?.fileId ?: m.document?.fileId)
    }

    override suspend fun postTextWithButton(text: String, replyTo: Long, saveId: String): Posted {
        val m = api.sendMessage(channelId, text, html = false, replyTo = replyTo, keyboard = analyzeKeyboard(saveId))
        return Posted(m.messageId, null)
    }

    private fun analyzeKeyboard(saveId: String) = listOf(listOf(InlineButton(ANALYZE, "an:$saveId")))

    companion object {
        const val ANALYZE = "🔍 Analyze"
    }
}
