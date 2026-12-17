package com.qualityhoarder.save

import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.instagram.CommentsResult
import com.qualityhoarder.instagram.CommentsStatus
import com.qualityhoarder.instagram.InstagramCommentsClient
import com.qualityhoarder.link.LinkParser

/** Instagram comments for a save, through the app's own paginated fetch. */
class InstagramCommentsSource(private val client: InstagramCommentsClient) : CommentsSource {
    override suspend fun fetch(record: SaveRecord, limit: Int): CommentsResult {
        val pk = record.shortcode
            ?.let { code -> runCatching { LinkParser.shortcodeToPk(code) }.getOrNull() }
            ?: return CommentsResult(emptyList(), CommentsStatus.UNAVAILABLE, "no shortcode", false)
        return client.fetch(pk, limit)
    }
}
