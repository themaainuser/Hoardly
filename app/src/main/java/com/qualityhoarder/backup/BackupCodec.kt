package com.qualityhoarder.backup

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.SaveRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Everything the pinned backup holds. Never secrets: only saves and message links. */
@Serializable
data class BackupSnapshot(
    val version: Int = 1,
    val createdAt: Long,
    val saves: List<SaveRecord>,
    val links: List<BotMessageLink>,
)

object BackupCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(s: BackupSnapshot): String = json.encodeToString(BackupSnapshot.serializer(), s)
    fun decode(json: String): BackupSnapshot =
        this.json.decodeFromString(BackupSnapshot.serializer(), json)
}
