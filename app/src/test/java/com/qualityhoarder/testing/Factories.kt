package com.qualityhoarder.testing

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveStatus
import com.qualityhoarder.media.MediaFormat
import com.qualityhoarder.media.MediaInfo
import com.qualityhoarder.save.CommentDoc

/** A record with every field filled; override any field by name. */
fun record(
    id: String = "save-1",
    url: String = "https://www.instagram.com/reel/C9xYz/",
    platform: String = "instagram",
    shortcode: String? = "C9xYz",
    note: String? = "the transition at 0:04 is so clean",
    savedAt: Long = 1_797_484_320_000L,
    status: SaveStatus = SaveStatus.IN_CHANNEL,
    error: String? = null,
    attempts: Int = 1,
    uploader: String? = "someone",
    caption: String? = "full original caption",
    postedAt: Long? = 1_796_925_780_000L,
    durationSec: Int? = 27,
    likeCount: Long? = 12034L,
    viewCount: Long? = null,
    commentsJson: String? =
        """[{"username":"a_user","text":"the cut at 0:04 😮","like_count":210,"posted_at":"2026-12-10T19:00:00Z"}]""",
    commentsStatus: String? = "ok",
    width: Int? = 1080,
    height: Int? = 1920,
    sizeBytes: Long? = 8_123_456L,
    localVideoPath: String? = "/cache/v.mp4",
    thumbnailPath: String? = "/files/t.jpg",
    tooBigToFetchBack: Boolean = false,
    noVideo: Boolean = false,
    jsonMessageId: Long? = 10L,
    jsonFileId: String? = "json-file",
    videoMessageId: Long? = 11L,
    videoFileId: String? = "video-file",
    openAiFileId: String? = "file-abc",
    openAiFileUsedAt: Long? = 1_765_100_000_000L,
) = SaveRecord(
    id = id, url = url, platform = platform, shortcode = shortcode, note = note, savedAt = savedAt,
    status = status, error = error, attempts = attempts, uploader = uploader, caption = caption,
    postedAt = postedAt, durationSec = durationSec, likeCount = likeCount, viewCount = viewCount,
    commentsJson = commentsJson, commentsStatus = commentsStatus, width = width, height = height,
    sizeBytes = sizeBytes, localVideoPath = localVideoPath, thumbnailPath = thumbnailPath,
    tooBigToFetchBack = tooBigToFetchBack, noVideo = noVideo, jsonMessageId = jsonMessageId,
    jsonFileId = jsonFileId, videoMessageId = videoMessageId, videoFileId = videoFileId,
    openAiFileId = openAiFileId, openAiFileUsedAt = openAiFileUsedAt,
)

fun link(
    messageId: Long = 100L,
    saveId: String? = "save-1",
    kind: LinkKind = LinkKind.VIDEO,
    openAiResponseId: String? = null,
    createdAt: Long = 1_797_484_320_000L,
    answered: Boolean = false,
) = BotMessageLink(messageId, saveId, kind, openAiResponseId, createdAt, answered)

private fun mbToBytes(mb: Int?): Long? = mb?.toLong()?.shl(20)

/** Muxed MP4 format. `mb == null` means unknown size. */
fun fmt(id: String, height: Int, mb: Int?, vcodec: String? = null) =
    MediaFormat(id, "mp4", hasVideo = true, hasAudio = true, height = height, estBytes = mbToBytes(mb), vcodec = vcodec)

/** Video-only MP4 format. */
fun vOnly(id: String, height: Int, mb: Int?, vcodec: String? = null) =
    MediaFormat(id, "mp4", hasVideo = true, hasAudio = false, height = height, estBytes = mbToBytes(mb), vcodec = vcodec)

/** Audio-only M4A format. [abr] is the audio bitrate in kbps. */
fun aOnly(id: String, mb: Int?, acodec: String? = null, abr: Double? = null) =
    MediaFormat(
        id, "m4a", hasVideo = false, hasAudio = true, height = null, estBytes = mbToBytes(mb),
        acodec = acodec, abr = abr,
    )

fun info(
    description: String? = "full original caption",
    uploader: String? = "someone",
    timestampSec: Long? = 1_796_925_780L,
    durationSec: Int? = 27,
    likeCount: Long? = 12034L,
    viewCount: Long? = null,
    width: Int? = 1080,
    height: Int? = 1920,
    isVideo: Boolean = true,
    formats: List<MediaFormat> = listOf(fmt("18", 720, 8)),
    comments: List<CommentDoc> = emptyList(),
) = MediaInfo(
    description, uploader, timestampSec, durationSec, likeCount, viewCount, width, height,
    isVideo, formats, comments,
)
