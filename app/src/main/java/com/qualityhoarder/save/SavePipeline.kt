package com.qualityhoarder.save

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.data.SaveStatus
import com.qualityhoarder.instagram.CommentsResult
import com.qualityhoarder.instagram.CommentsStatus
import com.qualityhoarder.link.InstagramLink
import com.qualityhoarder.link.LinkParser
import com.qualityhoarder.link.OtherVideoLink
import com.qualityhoarder.media.FormatChoice
import com.qualityhoarder.media.FormatSelector
import com.qualityhoarder.media.MediaFetcher
import com.qualityhoarder.telegram.TelegramException
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Comments for an Instagram save. Other platforms take theirs from the probe. */
interface CommentsSource {
    suspend fun fetch(record: SaveRecord, limit: Int): CommentsResult
}

/** Writes a small JPEG preview of [video] to [out]. Returns null when it can't. */
interface Thumbnailer {
    fun make(video: File, out: File): File?
}

sealed interface PipelineResult {
    data object Done : PipelineResult
    data class Retry(val reason: String) : PipelineResult
    data class Failed(val userMessage: String, val sessionExpired: Boolean = false) : PipelineResult
}

/**
 * One save: probe and download, comments, the JSON post, the video post, then deleting the local
 * files. Each step stores its result on the record, so a re-run skips finished steps: nothing is
 * posted twice, and the video is deleted only after its post exists. Errors become curated
 * messages; raw exception text never reaches the record or the result.
 */
class SavePipeline(
    private val repo: SaveRepository,
    private val media: MediaFetcher,
    private val comments: CommentsSource,
    private val poster: ChannelPoster,
    private val thumbs: Thumbnailer,
    private val workDir: (String) -> File,
    private val thumbDir: File,
    private val cookiesFile: () -> File?,
    private val commentLimit: Int,
    private val clock: () -> Long,
    private val onSaved: suspend () -> Unit,
    private val resolveShareLink: suspend (String) -> String,
) {
    /** Set when this run saw an expired Instagram session, from the comments or the download. */
    var lastSessionExpired: Boolean = false
        private set

    /** Called as each step starts (DOWNLOADING, COLLECTING, UPLOADING), for the progress notification. */
    var onStep: suspend (SaveStatus) -> Unit = {}

    private var lastStep: SaveStatus? = null

    suspend fun run(saveId: String): PipelineResult {
        lastSessionExpired = false
        lastStep = null
        val stored = repo.get(saveId) ?: return PipelineResult.Failed(MSG_NOT_FOUND)
        if (stored.status == SaveStatus.IN_CHANNEL) return PipelineResult.Done
        var rec = save(stored.copy(attempts = stored.attempts + 1, error = null))
        try {
            if (needsDownload(rec)) rec = download(rec)
            if (rec.commentsStatus == null) rec = collectComments(rec)
            if (rec.jsonMessageId == null) rec = postJson(rec)
            if (rec.videoMessageId == null) rec = postVideo(rec)
            workDir(rec.id).deleteRecursively()
            save(rec.copy(localVideoPath = null, status = SaveStatus.IN_CHANNEL, error = null))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail(saveId, e)
        }
        try {
            onSaved()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The save is in the channel; the backup catches up on the next save.
        }
        return PipelineResult.Done
    }

    private fun needsDownload(rec: SaveRecord): Boolean =
        rec.videoMessageId == null && !rec.noVideo && rec.localVideoPath?.let { File(it).isFile } != true

    /**
     * Resolve a raw /share/ link, then probe, choose a format, download into [workDir], check the
     * real size, make the thumbnail.
     */
    private suspend fun download(start: SaveRecord): SaveRecord {
        var rec = enter(start, SaveStatus.DOWNLOADING)
        if (LinkParser.isShareLink(rec.url)) rec = resolveShare(rec)
        val instagram = rec.platform == INSTAGRAM
        val cookies = if (instagram) cookiesFile() else null
        val info = ytDlp(cookies) { probe(rec.url, cookies, wantComments = !instagram) }
        if (!info.isVideo) throw StepFailure(PipelineResult.Failed(MSG_NOT_VIDEO))
        rec = rec.copy(
            uploader = info.uploader, caption = info.description, postedAt = info.timestampSec?.times(1000),
            durationSec = info.durationSec, likeCount = info.likeCount, viewCount = info.viewCount,
            width = info.width, height = info.height,
        )
        if (!instagram) {
            rec = rec.copy(
                commentsJson = SaveDocumentJson.encodeComments(info.comments.take(commentLimit)),
                commentsStatus = CommentsStatus.OK.stored(),
            )
        }
        rec = save(rec)

        val pick = FormatSelector.choose(info.formats) as? FormatChoice.Pick
        val video = pick?.let { p -> ytDlp(cookies) { download(rec.url, p.spec, cookies, workDir(rec.id)) } }
        val size = video?.length() ?: 0L
        if (video == null || size > MAX_UPLOAD_BYTES) {
            video?.delete()
            return save(rec.copy(noVideo = true, localVideoPath = null, sizeBytes = null, tooBigToFetchBack = false))
        }
        thumbDir.mkdirs()
        val thumb = try {
            thumbs.make(video, File(thumbDir, "${rec.id}.jpg"))
        } catch (e: Exception) {
            null
        }
        return save(
            rec.copy(
                noVideo = false, localVideoPath = video.absolutePath, sizeBytes = size,
                tooBigToFetchBack = size > MAX_FETCH_BYTES, thumbnailPath = thumb?.absolutePath,
            ),
        )
    }

    /**
     * The share sheet couldn't resolve this /share/ link, so it was saved raw. An IOException here
     * is a network retry (see [classify]). The record takes the resolved link's url, platform and
     * shortcode, as if it had been shared resolved.
     */
    private suspend fun resolveShare(rec: SaveRecord): SaveRecord =
        when (val link = LinkParser.classify(resolveShareLink(rec.url))) {
            is InstagramLink -> save(rec.copy(url = link.url, platform = INSTAGRAM, shortcode = link.shortcode))
            is OtherVideoLink -> save(rec.copy(url = link.url, platform = link.host, shortcode = null))
            null -> rec
        }

    /**
     * Instagram only; never fails the save. A network drop before any comment arrived is retried
     * (the status stays unset) until the last attempt, which stores "unavailable" and carries on.
     * A link with no shortcode (e.g. an unresolved /share/ link) has no comments to ask for.
     */
    private suspend fun collectComments(start: SaveRecord): SaveRecord {
        val rec = enter(start, SaveStatus.COLLECTING)
        val result = if (rec.shortcode == null) {
            CommentsResult(emptyList(), CommentsStatus.UNAVAILABLE, "no shortcode", false)
        } else try {
            comments.fetch(rec, commentLimit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CommentsResult(emptyList(), CommentsStatus.UNAVAILABLE, "error", false)
        }
        if (result.sessionExpired) lastSessionExpired = true
        if (result.status == CommentsStatus.UNAVAILABLE && result.transient && rec.attempts < MAX_ATTEMPTS) {
            throw StepFailure(PipelineResult.Retry(MSG_NETWORK))
        }
        return save(
            rec.copy(
                commentsJson = SaveDocumentJson.encodeComments(result.comments.take(commentLimit)),
                commentsStatus = result.status.stored(),
            ),
        )
    }

    private suspend fun postJson(start: SaveRecord): SaveRecord {
        var rec = enter(start, SaveStatus.UPLOADING)
        val name = "reel_${rec.shortcode ?: rec.id}.json"
        val file = File(workDir(rec.id).apply { mkdirs() }, name)
        file.writeText(SaveDocumentJson.encode(rec.toDocument()))
        val posted = poster.postJson(file, name)
        rec = save(rec.copy(jsonMessageId = posted.messageId, jsonFileId = posted.fileId))
        repo.putLink(BotMessageLink(posted.messageId, rec.id, LinkKind.JSON, createdAt = clock()))
        return rec
    }

    /** The video, or the text post when there is no video, as a reply to the JSON post. */
    private suspend fun postVideo(start: SaveRecord): SaveRecord {
        var rec = enter(start, SaveStatus.UPLOADING)
        val replyTo = checkNotNull(rec.jsonMessageId)
        val caption = CaptionFormatter.build(rec.note, rec.uploader, rec.caption, rec.url)
        val posted = if (rec.noVideo) {
            poster.postTextWithButton("$caption\n$TOO_LARGE_LINE", replyTo, rec.id)
        } else {
            val video = File(checkNotNull(rec.localVideoPath))
            poster.postVideo(video, caption, replyTo, rec.id, rec.width, rec.height, rec.durationSec)
        }
        rec = save(rec.copy(videoMessageId = posted.messageId, videoFileId = posted.fileId))
        repo.putLink(BotMessageLink(posted.messageId, rec.id, LinkKind.VIDEO, createdAt = clock()))
        return rec
    }

    /** Stores the failure on the latest record (a step may have saved progress before throwing). */
    private suspend fun fail(saveId: String, e: Exception): PipelineResult {
        val latest = repo.get(saveId) ?: return PipelineResult.Failed(MSG_NOT_FOUND)
        var result = classify(e, latest)
        if (result is PipelineResult.Retry && latest.attempts >= maxAttempts(result.reason)) {
            result = PipelineResult.Failed(atCap(result.reason))
        }
        when (result) {
            is PipelineResult.Failed -> {
                if (result.sessionExpired) lastSessionExpired = true
                save(latest.copy(status = SaveStatus.FAILED, error = result.userMessage))
            }
            is PipelineResult.Retry -> save(latest.copy(error = result.reason))
            PipelineResult.Done -> Unit
        }
        return result
    }

    /**
     * Attempts in all (counting this one) before a retry becomes a failure. A rate limit gets just
     * one retry: Instagram has just pushed back on the owner's session, so pressing on is not
     * human pace (spec §4).
     */
    private fun maxAttempts(reason: String): Int =
        if (reason == MSG_RATE_LIMITED) MAX_RATE_LIMITED_ATTEMPTS else MAX_ATTEMPTS

    /** The failure for a retry reason at its cap: "<reason>. Tap Retry to try again." */
    private fun atCap(reason: String): String = when (reason) {
        MSG_DOWNLOAD -> MSG_DOWNLOAD
        MSG_RATE_LIMITED -> MSG_BLOCKED
        else -> reason.replace(", will retry", ". Tap Retry to try again.")
    }

    private fun classify(e: Exception, rec: SaveRecord): PipelineResult = when (e) {
        is StepFailure -> e.result
        is MediaFailure -> when {
            // A photo post or carousel: retrying can't help.
            e.notVideo -> PipelineResult.Failed(MSG_NOT_VIDEO)
            !e.loginProblem || rec.platform != INSTAGRAM -> PipelineResult.Retry(MSG_DOWNLOAD)
            // No session, or yt-dlp says the cookies died: the owner must log in again.
            e.cookiesInvalid || !e.hadSession -> PipelineResult.Failed(MSG_LOGIN, sessionExpired = true)
            // Logged in, so "rate-limit reached or login required" is most likely a rate limit.
            else -> PipelineResult.Retry(MSG_RATE_LIMITED)
        }
        is TelegramException ->
            if (e.code in 400..499 && e.code != 429) PipelineResult.Failed("Telegram: ${e.description}")
            else PipelineResult.Retry(MSG_NETWORK)
        is IOException -> PipelineResult.Retry(MSG_NETWORK)
        else -> PipelineResult.Retry(MSG_DOWNLOAD)
    }

    /** Runs a yt-dlp call. Its raw message is read once for the login checks, then dropped. */
    private suspend fun <T> ytDlp(cookies: File?, block: suspend MediaFetcher.() -> T): T = try {
        media.block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val msg = e.message.orEmpty()
        throw MediaFailure(
            notVideo = NOT_VIDEO_ERRORS.any { msg.contains(it, ignoreCase = true) },
            loginProblem = msg.contains("login", ignoreCase = true) || msg.contains("Restricted"),
            cookiesInvalid = msg.contains("no longer valid", ignoreCase = true),
            hadSession = cookies != null,
        )
    }

    private suspend fun enter(rec: SaveRecord, status: SaveStatus): SaveRecord {
        if (lastStep != status) {
            lastStep = status
            onStep(status)
        }
        return if (rec.status == status) rec else save(rec.copy(status = status))
    }

    private suspend fun save(rec: SaveRecord): SaveRecord {
        repo.update(rec)
        return rec
    }

    private fun CommentsStatus.stored(): String = name.lowercase()

    private class StepFailure(val result: PipelineResult) : Exception("step failed")
    private class MediaFailure(
        val notVideo: Boolean,
        val loginProblem: Boolean,
        val cookiesInvalid: Boolean,
        val hadSession: Boolean,
    ) : Exception("yt-dlp failed")

    companion object {
        const val MAX_ATTEMPTS = 5
        const val MAX_RATE_LIMITED_ATTEMPTS = 2
        const val MSG_NETWORK = "Network problem, will retry"
        const val MSG_LOGIN = "Instagram login needed"
        const val MSG_RATE_LIMITED = "Instagram is limiting requests, will retry"
        // The shipped yt-dlp can't tell an expired session from a block, hence the login hint.
        const val MSG_BLOCKED = "Instagram blocked the download. Try again later, or log in again in QualityHoarder."
        const val MSG_DOWNLOAD = "Download failed"
        const val MSG_NOT_VIDEO = "Not a video, not saved"
        const val MSG_NOT_FOUND = "Save not found"
        const val TOO_LARGE_LINE = "⚠️ Video too large to upload; not kept."
        private const val INSTAGRAM = "instagram"
        private const val MAX_UPLOAD_BYTES = 50L shl 20
        private const val MAX_FETCH_BYTES = 20L shl 20

        // yt-dlp 2025.11.12 for a photo post: logged in, then logged out.
        private val NOT_VIDEO_ERRORS = listOf("No video formats found", "There is no video in this post")
    }
}
