package com.qualityhoarder.share

import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.link.InstagramLink
import com.qualityhoarder.link.LinkParser
import com.qualityhoarder.link.LinkResolver
import com.qualityhoarder.link.OtherVideoLink
import com.qualityhoarder.link.SourceLink
import java.io.IOException

sealed interface Intake {
    data object NoUrl : Intake
    data class AlreadySaved(val record: SaveRecord) : Intake
    data class Ready(val link: SourceLink) : Intake
    data class Failed(val message: String) : Intake
}

class ShareIntake(private val resolver: LinkResolver, private val repo: SaveRepository) {

    /**
     * A `/share/` link is resolved first. If that fails, the raw link is saved (an instagram.com
     * one as platform instagram with no shortcode) and the save job resolves it before probing.
     */
    suspend fun inspect(sharedText: String?): Intake {
        val first = LinkParser.firstUrl(sharedText) ?: return Intake.NoUrl
        val resolved = if (LinkParser.isShareLink(first)) {
            try { resolver.resolve(first) } catch (e: IOException) { first }
        } else first
        if (LinkParser.isInstagramStory(resolved)) return Intake.Failed(STORIES_MESSAGE)
        val link = LinkParser.classify(resolved) ?: return Intake.NoUrl
        val existing = repo.findByUrl(link.url)
        return if (existing != null) Intake.AlreadySaved(existing) else Intake.Ready(link)
    }

    /** Creates the record; the caller enqueues the job. Always a new record. */
    suspend fun save(link: SourceLink, note: String?, now: Long): SaveRecord = when (link) {
        is InstagramLink -> repo.create(link.url, "instagram", link.shortcode, note, now)
        is OtherVideoLink -> repo.create(link.url, link.host, null, note, now)
    }

    companion object {
        const val STORIES_MESSAGE = "Stories can't be saved yet"
    }
}
