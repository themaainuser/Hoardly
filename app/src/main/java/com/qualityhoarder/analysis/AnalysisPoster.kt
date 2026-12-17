package com.qualityhoarder.analysis

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.telegram.TelegramApi
import com.qualityhoarder.telegram.TelegramException
import com.qualityhoarder.telegram.TgText

/**
 * Posts a finished analysis in place of its placeholder: the first chunk edits the placeholder,
 * each later chunk replies to the one before. Every post is linked as ANALYSIS, so a reply to any
 * of them refines it. HTML that Telegram can't parse is sent again as plain text. Posting resumes
 * from a [SavedResult]'s progress, so a retry never posts a chunk twice.
 */
internal class AnalysisPoster(
    private val telegram: TelegramApi,
    private val channelId: Long,
    private val repo: SaveRepository,
    private val clock: () -> Long,
) {
    /**
     * Posts the chunks of [from] that aren't posted yet. [onPosted] gets the new progress after
     * each chunk. Throws on the first failure, with the progress so far already reported.
     */
    suspend fun post(job: AnalysisJob, from: SavedResult, onPosted: suspend (SavedResult) -> Unit) {
        val chunks = TgText.split(from.text, MAX_MESSAGE)
        var progress = from
        while (progress.chunksPosted < chunks.size) {
            val index = progress.chunksPosted
            val id = if (index == 0) {
                edit(job.placeholderMessageId, chunks[0])
                job.placeholderMessageId
            } else {
                send(chunks[index], replyTo = progress.lastMessageId ?: job.placeholderMessageId)
            }
            repo.putLink(BotMessageLink(id, job.saveId, LinkKind.ANALYSIS, null, clock()))
            progress = progress.copy(chunksPosted = index + 1, lastMessageId = id)
            onPosted(progress)
        }
    }

    private suspend fun edit(messageId: Long, chunk: String) {
        try {
            telegram.editMessageText(channelId, messageId, chunk, html = true)
        } catch (e: TelegramException) {
            when {
                isNotModified(e) -> Unit // a retry posting the same text again
                isParseError(e) -> telegram.editMessageText(channelId, messageId, plain(chunk), html = false)
                else -> throw e
            }
        }
    }

    private suspend fun send(chunk: String, replyTo: Long): Long = try {
        telegram.sendMessage(channelId, chunk, html = true, replyTo = replyTo).messageId
    } catch (e: TelegramException) {
        if (!isParseError(e)) throw e
        telegram.sendMessage(channelId, plain(chunk), html = false, replyTo = replyTo).messageId
    }

    companion object {
        const val MAX_MESSAGE = 4096

        private val TAG = Regex("<[^>]*>")
        private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|lt|gt|amp|quot);")

        private fun isParseError(e: TelegramException) =
            e.code == 400 && e.description.contains("can't parse entities", ignoreCase = true)

        private fun isNotModified(e: TelegramException) =
            e.code == 400 && e.description.contains("message is not modified", ignoreCase = true)

        /** A sanitized HTML chunk as plain text: tags removed, entities decoded. */
        internal fun plain(html: String): String = ENTITY.replace(TAG.replace(html, "")) { m ->
            when (val name = m.groupValues[1]) {
                "lt" -> "<"
                "gt" -> ">"
                "amp" -> "&"
                "quot" -> "\""
                else -> {
                    val cp = if (name[1] == 'x' || name[1] == 'X') name.substring(2).toIntOrNull(16) else name.substring(1).toIntOrNull()
                    if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
                }
            }
        }
    }
}
