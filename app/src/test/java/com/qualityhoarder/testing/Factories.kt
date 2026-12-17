package com.qualityhoarder.testing

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveStatus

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
