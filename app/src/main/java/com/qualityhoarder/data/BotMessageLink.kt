package com.qualityhoarder.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

enum class LinkKind { JSON, VIDEO, PROMPT, ANALYSIS, BACKUP, OTHER }

/** Maps a channel message to the save (and OpenAI response) it belongs to. [createdAt] is epoch ms. */
@Serializable
@Entity(tableName = "bot_messages")
data class BotMessageLink(
    @PrimaryKey val messageId: Long,
    val saveId: String?,
    val kind: LinkKind,
    val openAiResponseId: String? = null,
    val createdAt: Long,
    val answered: Boolean = false,
)
