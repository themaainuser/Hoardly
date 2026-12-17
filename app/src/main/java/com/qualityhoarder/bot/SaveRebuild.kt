package com.qualityhoarder.bot

import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveStatus
import com.qualityhoarder.save.SaveDocumentJson
import com.qualityhoarder.telegram.TgDocument
import com.qualityhoarder.telegram.TgMessage
import java.time.OffsetDateTime

/** Pure: a minimal save rebuilt from a channel post and the JSON it replies to (spec §7.4 step 1). */
object SaveRebuild {
    /** Throws when [json] isn't a save document. */
    fun fromDocument(
        saveId: String,
        json: String,
        tapped: TgMessage,
        jsonPost: TgMessage,
        document: TgDocument,
        now: Long,
    ): SaveRecord {
        val doc = SaveDocumentJson.decode(json)
        val savedAt = runCatching { OffsetDateTime.parse(doc.savedAt).toInstant().toEpochMilli() }.getOrDefault(now)
        return SaveRecord(
            id = saveId,
            url = doc.source.url,
            platform = doc.source.platform,
            shortcode = doc.source.shortcode,
            note = doc.myNote,
            savedAt = savedAt,
            status = SaveStatus.IN_CHANNEL,
            uploader = doc.source.uploader,
            caption = doc.caption,
            durationSec = doc.source.durationSec,
            likeCount = doc.source.likeCount,
            viewCount = doc.source.viewCount,
            commentsJson = SaveDocumentJson.encodeComments(doc.comments),
            commentsStatus = doc.commentsStatus,
            videoMessageId = tapped.messageId,
            videoFileId = tapped.video?.fileId,
            jsonMessageId = jsonPost.messageId,
            jsonFileId = document.fileId,
        )
    }
}
