package com.qualityhoarder.telegram

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Bot API types. Everything except the identifying fields is nullable or defaulted so that
 * decoding never fails, including for an inaccessible message (`date == 0`).
 */
@Serializable
data class TgUpdate(
    @SerialName("update_id") val updateId: Long,
    val message: TgMessage? = null,
    @SerialName("channel_post") val channelPost: TgMessage? = null,
    @SerialName("callback_query") val callbackQuery: TgCallbackQuery? = null,
    @SerialName("my_chat_member") val myChatMember: TgChatMemberUpdated? = null,
)

@Serializable
data class TgMessage(
    @SerialName("message_id") val messageId: Long,
    val chat: TgChat,
    val date: Long,
    val text: String? = null,
    val caption: String? = null,
    val video: TgVideo? = null,
    val document: TgDocument? = null,
    @SerialName("reply_to_message") val replyToMessage: TgMessage? = null,
    val from: TgUser? = null,
) {
    /** Telegram sends `date == 0` for a MaybeInaccessibleMessage. */
    val isInaccessible: Boolean get() = date == 0L
}

@Serializable
data class TgChat(
    val id: Long,
    val type: String,
    val title: String? = null,
    @SerialName("pinned_message") val pinnedMessage: TgMessage? = null,
)

@Serializable
data class TgUser(
    val id: Long,
    @SerialName("is_bot") val isBot: Boolean = false,
    val username: String? = null,
)

@Serializable
data class TgCallbackQuery(
    val id: String,
    val from: TgUser,
    val message: TgMessage? = null,
    val data: String? = null,
)

@Serializable
data class TgChatMember(
    val status: String,
    val user: TgUser,
)

@Serializable
data class TgChatMemberUpdated(
    val chat: TgChat,
    val from: TgUser,
    @SerialName("new_chat_member") val newChatMember: TgChatMember,
)

@Serializable
data class TgVideo(
    @SerialName("file_id") val fileId: String,
    @SerialName("file_size") val fileSize: Long? = null,
)

@Serializable
data class TgDocument(
    @SerialName("file_id") val fileId: String,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("file_size") val fileSize: Long? = null,
)

/** Result of `getFile`. */
@Serializable
internal data class TgFile(
    @SerialName("file_id") val fileId: String,
    @SerialName("file_size") val fileSize: Long? = null,
    @SerialName("file_path") val filePath: String? = null,
)

data class InlineButton(val text: String, val callbackData: String)
