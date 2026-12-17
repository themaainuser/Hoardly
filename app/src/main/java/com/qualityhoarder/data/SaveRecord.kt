package com.qualityhoarder.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

enum class SaveStatus { QUEUED, DOWNLOADING, COLLECTING, UPLOADING, IN_CHANNEL, FAILED }

/** One saved video. All `Long` time fields are epoch milliseconds. */
@Serializable
@Entity(tableName = "saves")
data class SaveRecord(
    @PrimaryKey val id: String,
    val url: String,
    val platform: String,
    val shortcode: String?,
    val note: String?,
    val savedAt: Long,
    val status: SaveStatus = SaveStatus.QUEUED,
    val error: String? = null,
    val attempts: Int = 0,
    val uploader: String? = null,
    val caption: String? = null,
    val postedAt: Long? = null,
    val durationSec: Int? = null,
    val likeCount: Long? = null,
    val viewCount: Long? = null,
    /** A serialized `List<CommentDoc>`. */
    val commentsJson: String? = null,
    val commentsStatus: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val sizeBytes: Long? = null,
    val localVideoPath: String? = null,
    val thumbnailPath: String? = null,
    val tooBigToFetchBack: Boolean = false,
    val noVideo: Boolean = false,
    val jsonMessageId: Long? = null,
    val jsonFileId: String? = null,
    val videoMessageId: Long? = null,
    val videoFileId: String? = null,
    val openAiFileId: String? = null,
    val openAiFileUsedAt: Long? = null,
)
