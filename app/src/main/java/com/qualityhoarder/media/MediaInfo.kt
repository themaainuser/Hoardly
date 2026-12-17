package com.qualityhoarder.media

import com.qualityhoarder.save.CommentDoc

data class MediaFormat(
    val id: String,
    val ext: String?,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val height: Int?,
    val estBytes: Long?,
)

data class MediaInfo(
    val description: String?,
    val uploader: String?,
    val timestampSec: Long?,
    val durationSec: Int?,
    val likeCount: Long?,
    val viewCount: Long?,
    val width: Int?,
    val height: Int?,
    val isVideo: Boolean,
    val formats: List<MediaFormat>,
    val comments: List<CommentDoc>,
)
