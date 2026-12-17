package com.qualityhoarder.analysis

import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.media.FormatChoice
import com.qualityhoarder.media.FormatSelector
import com.qualityhoarder.media.MediaFetcher
import com.qualityhoarder.telegram.TelegramApi
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** Gets a save's video back onto the phone for an analysis. */
interface VideoSource {
    /** Writes the video into [dir]; null when it can't be had. */
    suspend fun fetch(save: SaveRecord, dir: File): File?
}

/** One decoded sample of a video: JPEG frames in time order and a WAV of the audio (null: none). */
class MediaSample(val frames: List<ByteArray>, val wav: ByteArray?)

/** Reads frames and audio out of a video file. */
interface MediaSampler {
    suspend fun sample(video: File): MediaSample
}

/**
 * Spec §7.4 "Getting the video for an analysis": Telegram first (20 MB at most), else the original
 * link again with yt-dlp, with the Instagram cookies for an Instagram save. [cookies] writes the
 * cookies file (null when not logged in); it is deleted right after use. Failures give null, and
 * only their class names are [log]ged.
 */
class TelegramOrYtDlpVideoSource(
    private val telegram: TelegramApi,
    private val media: MediaFetcher,
    private val cookies: suspend () -> File?,
    private val log: (String) -> Unit = {},
) : VideoSource {
    override suspend fun fetch(save: SaveRecord, dir: File): File? {
        dir.mkdirs()
        val fileId = save.videoFileId
        if (!save.tooBigToFetchBack && fileId != null) {
            try {
                return telegram.downloadFile(fileId, File(dir, "video.mp4"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Telegram couldn't hand the video back (${e.javaClass.simpleName}); trying the original link")
            }
        }
        return downloadAgain(save, dir)
    }

    private suspend fun downloadAgain(save: SaveRecord, dir: File): File? {
        var cookieFile: File? = null
        try {
            if (save.platform == INSTAGRAM) cookieFile = cookies()
            val info = media.probe(save.url, cookieFile, wantComments = false)
            if (!info.isVideo) return null
            val pick = FormatSelector.choose(info.formats) as? FormatChoice.Pick ?: return null
            return media.download(save.url, pick.spec, cookieFile, dir)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Couldn't download the video again (${e.javaClass.simpleName})")
            return null
        } finally {
            cookieFile?.delete()
        }
    }

    private companion object {
        const val INSTAGRAM = "instagram"
    }
}
