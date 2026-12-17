package com.qualityhoarder.bot

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.telegram.TgCallbackQuery
import com.qualityhoarder.telegram.TgChatMemberUpdated
import com.qualityhoarder.telegram.TgMessage
import com.qualityhoarder.telegram.TgUpdate

data class RouterContext(
    val channelId: Long?,
    val ownerUserId: Long?,
    val linkOf: (Long) -> BotMessageLink?,
)

sealed interface BotAction {
    data class ChannelLinked(val chatId: Long, val title: String?, val ownerUserId: Long) : BotAction
    data class AnalyzeTapped(val callbackId: String, val saveId: String, val tapped: TgMessage?) : BotAction
    data class IdeaChosen(
        val callbackId: String,
        val saveId: String,
        val useNote: Boolean,
        val promptMessageId: Long,
    ) : BotAction
    data class IdeaReplied(
        val saveId: String,
        val promptMessageId: Long,
        val replyMessageId: Long,
        val idea: String,
    ) : BotAction
    data class RefineReplied(
        val saveId: String?,
        val analysisMessageId: Long,
        val replyMessageId: Long,
        val instruction: String,
        val previousResponseId: String?,
        val repliedText: String,
    ) : BotAction
    data class LostTrack(val replyMessageId: Long) : BotAction
    data class IgnoredCallback(val callbackId: String) : BotAction
    data class Ignore(val reason: String) : BotAction
}

/** Pure: decides what a Telegram update means. No I/O. */
object UpdateRouter {
    private const val MAX_CALLBACK_BYTES = 64

    fun route(u: TgUpdate, ctx: RouterContext): BotAction = when {
        u.callbackQuery != null -> routeCallback(u.callbackQuery, ctx)
        u.channelPost != null -> routeChannelPost(u.channelPost, ctx)
        u.myChatMember != null -> routeMemberUpdate(u.myChatMember, ctx)
        else -> BotAction.Ignore("not handled")
    }

    private fun routeMemberUpdate(m: TgChatMemberUpdated, ctx: RouterContext): BotAction {
        val isAdminBot = m.chat.type == "channel" &&
            m.newChatMember.status == "administrator" &&
            m.newChatMember.user.isBot
        return if (isAdminBot && (ctx.channelId == null || ctx.channelId == m.chat.id)) {
            BotAction.ChannelLinked(m.chat.id, m.chat.title, m.from.id)
        } else {
            BotAction.Ignore("chat member update")
        }
    }

    private fun routeCallback(cb: TgCallbackQuery, ctx: RouterContext): BotAction {
        val ignored = BotAction.IgnoredCallback(cb.id)
        if (ctx.ownerUserId == null || cb.from.id != ctx.ownerUserId) return ignored
        val message = cb.message
        if (message == null || message.chat.id != ctx.channelId) return ignored
        val data = cb.data ?: return ignored
        if (data.toByteArray(Charsets.UTF_8).size > MAX_CALLBACK_BYTES) return ignored
        val parts = data.split(':')
        return when (parts[0]) {
            "an" -> if (parts.size == 2 && validId(parts[1])) {
                BotAction.AnalyzeTapped(cb.id, parts[1], message)
            } else {
                ignored
            }
            "idea" -> if (parts.size == 3 && validId(parts[1]) && (parts[2] == "note" || parts[2] == "none")) {
                BotAction.IdeaChosen(cb.id, parts[1], parts[2] == "note", message.messageId)
            } else {
                ignored
            }
            else -> ignored
        }
    }

    private fun validId(id: String) = id.isNotEmpty() && ':' !in id

    private fun routeChannelPost(post: TgMessage, ctx: RouterContext): BotAction {
        if (ctx.channelId == null || post.chat.id != ctx.channelId) return BotAction.Ignore("other chat")
        if (ctx.linkOf(post.messageId) != null) return BotAction.Ignore("own post")
        val reply = post.replyToMessage ?: return BotAction.Ignore("owner note")

        val text = post.text ?: post.caption
        val link = ctx.linkOf(reply.messageId)
        val action: BotAction? = if (link != null) {
            when (link.kind) {
                LinkKind.PROMPT -> link.saveId?.let {
                    BotAction.IdeaReplied(it, reply.messageId, post.messageId, text.orEmpty())
                }
                LinkKind.ANALYSIS -> BotAction.RefineReplied(
                    link.saveId, reply.messageId, post.messageId, text.orEmpty(),
                    link.openAiResponseId, reply.text ?: reply.caption ?: "",
                )
                else -> null
            }
        } else {
            val replied = reply.text ?: reply.caption ?: ""
            when {
                replied.startsWith("💭") -> BotAction.LostTrack(post.messageId)
                replied.startsWith("🔍") || replied.startsWith("✏️") -> BotAction.RefineReplied(
                    null, reply.messageId, post.messageId, text.orEmpty(), null, replied,
                )
                else -> null
            }
        }
        if (action == null) return BotAction.Ignore("reply to non-conversational message")
        if (text.isNullOrBlank()) return BotAction.Ignore("empty reply")
        return action
    }
}
