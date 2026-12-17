package com.qualityhoarder.save

import com.qualityhoarder.data.FakeSaveRepository
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.data.SaveStatus
import com.qualityhoarder.instagram.CommentsResult
import com.qualityhoarder.instagram.CommentsStatus
import com.qualityhoarder.telegram.TelegramException
import com.qualityhoarder.testing.fmt
import com.qualityhoarder.testing.info
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SavePipelineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_797_500_000_000L
    private val repo = FakeSaveRepository()
    private val media = FakeMediaFetcher()
    private val comments = FakeCommentsSource()
    private val poster = FakeChannelPoster()
    private val thumbs = FakeThumbnailer()
    private val resolver = FakeShareResolver()
    private val workDir: (String) -> File = { File(tmp.root, "cache/saves/$it") }
    private val thumbDir: File get() = File(tmp.root, "files/thumbs")
    private val cookies: File get() = File(tmp.root, "nobackup/cookies.txt")
    /** False means no Instagram session, so `cookiesFile()` returns null. */
    private var loggedIn = true
    private var saved = 0
    private lateinit var id: String
    private lateinit var pipeline: SavePipeline

    @Before fun setUp() = runBlocking {
        id = repo.create(
            "https://www.instagram.com/reel/C9xYz/", "instagram", "C9xYz", "the transition", 1_797_484_320_000L,
        ).id
        pipeline = newPipeline()
    }

    private fun newPipeline(r: SaveRepository = repo, limit: Int = 50) = SavePipeline(
        repo = r, media = media, comments = comments, poster = poster, thumbs = thumbs,
        workDir = workDir, thumbDir = thumbDir, cookiesFile = { if (loggedIn) cookies else null }, commentLimit = limit,
        clock = { now }, onSaved = { saved++ }, resolveShareLink = resolver::resolve,
    )

    private suspend fun rec(saveId: String = id): SaveRecord = repo.get(saveId)!!

    private suspend fun newYoutubeSave(): String =
        repo.create("https://www.youtube.com/shorts/abc123", "www.youtube.com", null, null, now).id

    // ---- brief tests ----

    @Test fun happyPathPostsJsonThenVideoThenDeletes() = runTest {
        val r = pipeline.run(id)
        assertEquals(PipelineResult.Done, r)
        assertEquals(listOf("json", "video"), poster.calls.map { it.kind })
        assertEquals(poster.jsonMessageId, poster.calls[1].replyTo)
        val rec = repo.get(id)!!; assertEquals(SaveStatus.IN_CHANNEL, rec.status); assertNull(rec.localVideoPath)
        assertFalse(workDir(id).resolve("video.mp4").exists()); assertNotNull(rec.thumbnailPath)
    }

    @Test fun resumeAfterVideoUploadFailureDoesNotRepostJson() = runTest {
        poster.failVideoOnce = IOException("net"); assertTrue(pipeline.run(id) is PipelineResult.Retry)
        assertTrue(workDir(id).resolve("video.mp4").exists())       // not deleted before the video post exists
        assertEquals(PipelineResult.Done, pipeline.run(id)); assertEquals(1, poster.calls.count { it.kind == "json" })
    }

    @Test fun notAVideoFails() = runTest {
        media.info = info(isVideo = false)
        assertEquals(PipelineResult.Failed("Not a video, not saved"), pipeline.run(id)); assertTrue(poster.calls.isEmpty())
    }

    @Test fun tooBigPostsTextWithButton() = runTest {
        media.info = info(formats = listOf(fmt("huge", 1080, 80)))
        pipeline.run(id); assertEquals(listOf("json", "text"), poster.calls.map { it.kind }); assertTrue(repo.get(id)!!.noVideo)
    }

    @Test fun commentsFailureStillSaves() = runTest {
        comments.result = CommentsResult(emptyList(), CommentsStatus.UNAVAILABLE, "500", false)
        assertEquals(PipelineResult.Done, pipeline.run(id)); assertEquals("unavailable", repo.get(id)!!.commentsStatus)
    }

    @Test fun expiredInstagramSessionIsReported() = runTest {
        comments.result = CommentsResult(emptyList(), CommentsStatus.UNAVAILABLE, "login", true)
        pipeline.run(id); assertTrue(pipeline.lastSessionExpired)
    }

    @Test fun telegram400FailsWithoutRetry() = runTest {
        poster.failJson = TelegramException(400, "Bad Request: chat not found", null)
        assertTrue(pipeline.run(id) is PipelineResult.Failed)
    }

    // ---- happy-path details ----

    @Test fun happyPathStoresIdsLinksThumbnailAndCallsOnSavedOnce() = runTest {
        pipeline.run(id)
        val rec = rec()
        assertEquals(500L, rec.jsonMessageId); assertEquals("json-file-id", rec.jsonFileId)
        assertEquals(501L, rec.videoMessageId); assertEquals("video-file-id", rec.videoFileId)
        assertNull(rec.error)
        assertEquals(1, rec.attempts)
        assertEquals(LinkKind.JSON, repo.link(500L)!!.kind)
        assertEquals(LinkKind.VIDEO, repo.link(501L)!!.kind)
        assertEquals(id, repo.link(501L)!!.saveId)
        assertEquals(now, repo.link(501L)!!.createdAt)
        assertEquals(File(thumbDir, "$id.jpg").absolutePath, rec.thumbnailPath)
        assertTrue(File(rec.thumbnailPath!!).exists())                // survives the cleanup
        assertFalse(workDir(id).exists())
        assertEquals(1, saved)
    }

    @Test fun jsonDocumentAndVideoPostCarryTheSave() = runTest {
        pipeline.run(id)
        val json = poster.calls[0]
        assertEquals("reel_C9xYz.json", json.fileName)
        val doc = SaveDocumentJson.decode(json.content!!)
        assertEquals("qualityhoarder.save/v1", doc.schema)
        assertEquals("the transition", doc.myNote)
        assertEquals("someone", doc.source.uploader)
        assertEquals("full original caption", doc.caption)
        assertEquals("ok", doc.commentsStatus)
        assertEquals(listOf("nice cut"), doc.comments.map { it.text })
        assertEquals(4L shl 20, doc.video!!.sizeBytes)
        val video = poster.calls[1]
        assertEquals(id, video.saveId)
        assertEquals(CaptionFormatter.build("the transition", "someone", "full original caption",
            "https://www.instagram.com/reel/C9xYz/"), video.text)
        assertEquals(1080, video.width); assertEquals(1920, video.height); assertEquals(27, video.durationSec)
    }

    @Test fun textPostSaysVideoWasNotKeptAndRepliesToJson() = runTest {
        media.info = info(formats = listOf(fmt("huge", 1080, 80)))
        pipeline.run(id)
        val text = poster.calls[1]
        assertEquals(poster.jsonMessageId, text.replyTo)
        assertEquals(id, text.saveId)
        assertTrue(text.text!!.endsWith("\n⚠️ Video too large to upload; not kept."))
        assertTrue(media.downloads.isEmpty())
        assertNull(SaveDocumentJson.decode(poster.calls[0].content!!).video)
        assertEquals(LinkKind.VIDEO, repo.link(poster.textMessageId)!!.kind)
        assertEquals(SaveStatus.IN_CHANNEL, rec().status)
    }

    @Test fun statusMovesThroughEachStep() = runTest {
        val recording = RecordingRepo(repo)
        val p = newPipeline(recording)
        val steps = mutableListOf<SaveStatus>()
        p.onStep = { steps += it }
        assertEquals(PipelineResult.Done, p.run(id))
        val distinct = recording.statuses.fold(listOf<SaveStatus>()) { acc, s -> if (acc.lastOrNull() == s) acc else acc + s }
        assertEquals(
            listOf(SaveStatus.QUEUED, SaveStatus.DOWNLOADING, SaveStatus.COLLECTING, SaveStatus.UPLOADING, SaveStatus.IN_CHANNEL),
            distinct,
        )
        assertEquals(listOf(SaveStatus.DOWNLOADING, SaveStatus.COLLECTING, SaveStatus.UPLOADING), steps)
    }

    @Test fun instagramProbeUsesCookiesAndAsksForNoComments() = runTest {
        pipeline.run(id)
        assertEquals(FakeMediaFetcher.Probe("https://www.instagram.com/reel/C9xYz/", cookies, false), media.probes.single())
        assertEquals(cookies, media.downloads.single().cookiesFile)
        assertEquals(workDir(id), media.downloads.single().outDir)
        assertEquals("18", media.downloads.single().spec)
        assertEquals(listOf(FakeCommentsSource.Fetch(id, 50)), comments.calls)
    }

    // ---- resume ----

    @Test fun resumeAfterJsonFailureDoesNotDownloadAgain() = runTest {
        poster.failJsonOnce = IOException("net")
        assertEquals(PipelineResult.Retry("Network problem, will retry"), pipeline.run(id))
        assertTrue(poster.calls.isEmpty())
        assertTrue(workDir(id).resolve("video.mp4").exists())
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals(1, media.downloads.size)
        assertEquals(1, comments.calls.size)
        assertEquals(listOf("json", "video"), poster.calls.map { it.kind })
        assertEquals(2, rec().attempts)
    }

    @Test fun missingVideoFileIsDownloadedAgainWithoutRepostingJson() = runTest {
        poster.failVideoOnce = IOException("net")
        pipeline.run(id)
        workDir(id).deleteRecursively()                               // the cache was cleared
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals(2, media.downloads.size)
        assertEquals(listOf("json", "video"), poster.calls.map { it.kind })
    }

    @Test fun finishedSaveIsNotRunAgain() = runTest {
        pipeline.run(id)
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals(2, poster.calls.size)
        assertEquals(1, media.probes.size)
        assertEquals(1, saved)
    }

    @Test fun failedSaveKeepsTempFilesAndDoesNotCallOnSaved() = runTest {
        poster.failVideo = TelegramException(400, "Bad Request: wrong file", null)
        assertEquals(PipelineResult.Failed("Telegram: Bad Request: wrong file"), pipeline.run(id))
        assertTrue(workDir(id).resolve("video.mp4").exists())
        val rec = rec()
        assertEquals(SaveStatus.FAILED, rec.status)
        assertEquals("Telegram: Bad Request: wrong file", rec.error)
        assertNotNull(rec.localVideoPath)
        assertEquals(500L, rec.jsonMessageId)                         // kept, so a retry doesn't repost it
        assertEquals(0, saved)
    }

    // ---- ruling C7: real file size ----

    @Test fun realFileOver50MbIsDeletedAndPostsTextWithoutVideo() = runTest {
        media.info = info(formats = listOf(fmt("18", 720, null)))     // unknown size: estimate is 0
        media.downloadBytes = (50L shl 20) + 1
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals(listOf("json", "text"), poster.calls.map { it.kind })
        val rec = rec()
        assertTrue(rec.noVideo)
        assertNull(rec.localVideoPath)
        assertNull(rec.thumbnailPath)
        assertFalse(workDir(id).resolve("video.mp4").exists())
        assertNull(SaveDocumentJson.decode(poster.calls[0].content!!).video)
    }

    @Test fun realFileOver20MbIsTooBigToFetchBack() = runTest {
        media.info = info(formats = listOf(fmt("18", 720, 8)))        // estimated at 8 MB
        media.downloadBytes = (20L shl 20) + 1
        assertEquals(PipelineResult.Done, pipeline.run(id))
        val rec = rec()
        assertTrue(rec.tooBigToFetchBack)
        assertFalse(rec.noVideo)
        assertEquals((20L shl 20) + 1, rec.sizeBytes)
        assertEquals(listOf("json", "video"), poster.calls.map { it.kind })
    }

    @Test fun realFileUnder20MbIsFetchableEvenIfEstimateWasUnknown() = runTest {
        media.info = info(formats = listOf(fmt("18", 720, null)))     // selector flags it too big
        media.downloadBytes = 20L shl 20
        pipeline.run(id)
        val rec = rec()
        assertFalse(rec.tooBigToFetchBack)
        assertEquals(20L shl 20, rec.sizeBytes)
    }

    // ---- non-Instagram comments come from the probe ----

    @Test fun nonInstagramTakesCommentsFromProbe() = runTest {
        val yt = newYoutubeSave()
        media.info = info(comments = (1..60).map { CommentDoc("u$it", "c$it", null, null) })
        assertEquals(PipelineResult.Done, pipeline.run(yt))
        assertEquals(FakeMediaFetcher.Probe("https://www.youtube.com/shorts/abc123", null, true), media.probes.single())
        assertNull(media.downloads.single().cookiesFile)
        assertTrue(comments.calls.isEmpty())
        val rec = rec(yt)
        assertEquals("ok", rec.commentsStatus)
        assertEquals((1..50).map { "c$it" }, SaveDocumentJson.decodeComments(rec.commentsJson!!).map { it.text })
        assertEquals("reel_$yt.json", poster.calls[0].fileName)
    }

    @Test fun commentsSourceExceptionStillSaves() = runTest {
        comments.error = IllegalArgumentException("bad header")
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals("unavailable", rec().commentsStatus)
        assertEquals("[]", rec().commentsJson!!.filterNot { it.isWhitespace() })
    }

    // ---- error mapping ----

    @Test fun telegram400FailureCarriesDescription() = runTest {
        poster.failJson = TelegramException(400, "Bad Request: chat not found", null)
        assertEquals(PipelineResult.Failed("Telegram: Bad Request: chat not found"), pipeline.run(id))
        assertEquals(SaveStatus.FAILED, rec().status)
        assertEquals("Telegram: Bad Request: chat not found", rec().error)
    }

    @Test fun telegram429And5xxRetry() = runTest {
        poster.failJsonOnce = TelegramException(429, "Too Many Requests: retry after 7", 7)
        assertEquals(PipelineResult.Retry("Network problem, will retry"), pipeline.run(id))
        poster.failJsonOnce = TelegramException(502, "Bad Gateway", null)
        assertEquals(PipelineResult.Retry("Network problem, will retry"), pipeline.run(id))
        assertEquals(PipelineResult.Done, pipeline.run(id))
    }

    private val loginOrRateLimit =
        "ERROR: [Instagram] C9xYz: Requested content is not available, rate-limit reached or login required"

    @Test fun ytDlpLoginErrorWithoutSessionFailsAsSessionExpired() = runTest {
        loggedIn = false
        media.probeError = IOException(loginOrRateLimit)
        assertEquals(PipelineResult.Failed("Instagram login needed", sessionExpired = true), pipeline.run(id))
        assertNull(media.probes.single().cookiesFile)
        assertTrue(pipeline.lastSessionExpired)
        assertEquals("Instagram login needed", rec().error)
        assertEquals(SaveStatus.FAILED, rec().status)
    }

    // F8 + F9: a rate limit gets one retry (two attempts in all), then the blocked wording.
    @Test fun ytDlpLoginErrorWhileLoggedInIsARateLimitThatRetriesOnceThenFails() = runTest {
        media.probeError = IOException(loginOrRateLimit)
        assertEquals(PipelineResult.Retry("Instagram is limiting requests, will retry"), pipeline.run(id))
        assertFalse(pipeline.lastSessionExpired)
        assertEquals(
            PipelineResult.Failed(
                "Instagram blocked the download. Try again later, or log in again in QualityHoarder.",
                sessionExpired = false,
            ),
            pipeline.run(id),
        )
        assertEquals(2, media.probes.size)
        assertEquals(2, rec().attempts)
        assertFalse(pipeline.lastSessionExpired)
        assertEquals(SaveStatus.FAILED, rec().status)
        assertEquals("Instagram blocked the download. Try again later, or log in again in QualityHoarder.", rec().error)
    }

    @Test fun rateLimitAfterOtherRetriesFailsOnceTwoAttemptsAreUsed() = runTest {
        poster.failJsonOnce = IOException("net")                       // attempt 1: a network retry
        assertEquals(PipelineResult.Retry("Network problem, will retry"), pipeline.run(id))
        workDir(id).deleteRecursively()                               // attempt 2 must probe again
        media.probeError = IOException(loginOrRateLimit)
        assertEquals(
            PipelineResult.Failed("Instagram blocked the download. Try again later, or log in again in QualityHoarder."),
            pipeline.run(id),
        )
    }

    @Test fun ytDlpInvalidCookiesWhileLoggedInFailsAsSessionExpired() = runTest {
        media.probeError = IOException(
            "WARNING: [Instagram] The provided Instagram account cookies are no longer valid\n$loginOrRateLimit",
        )
        assertEquals(PipelineResult.Failed("Instagram login needed", sessionExpired = true), pipeline.run(id))
        assertTrue(pipeline.lastSessionExpired)
    }

    @Test fun ytDlpRestrictedErrorWithoutSessionFailsAsSessionExpired() = runTest {
        loggedIn = false
        media.downloadError = IOException("ERROR: [Instagram] C9xYz: Restricted Video: You must be 18 years old")
        assertEquals(PipelineResult.Failed("Instagram login needed", sessionExpired = true), pipeline.run(id))
    }

    // ---- F1: yt-dlp's "not a video" errors fail at once ----

    @Test fun noVideoFormatsFoundFailsAsNotAVideoAfterOneProbe() = runTest {
        media.probeError = IOException("ERROR: [Instagram] DAbCd: No video formats found!; please report this issue")
        assertEquals(PipelineResult.Failed("Not a video, not saved"), pipeline.run(id))
        assertEquals(1, media.probes.size)
        assertEquals(SaveStatus.FAILED, rec().status)
        assertEquals("Not a video, not saved", rec().error)
        assertTrue(poster.calls.isEmpty())
        assertFalse(pipeline.lastSessionExpired)
    }

    @Test fun noVideoInThisPostFailsAsNotAVideoAfterOneProbe() = runTest {
        loggedIn = false
        media.probeError = IOException("ERROR: [Instagram] DAbCd: There is no video in this post")
        assertEquals(PipelineResult.Failed("Not a video, not saved"), pipeline.run(id))
        assertEquals(1, media.probes.size)
        assertEquals(SaveStatus.FAILED, rec().status)
        assertTrue(poster.calls.isEmpty())
    }

    @Test fun instagramLinkWithoutShortcodeUsesCookiesAndStoresCommentsUnavailableWithoutARequest() = runTest {
        val tv = repo.create("https://www.instagram.com/tv/XYZ/", "instagram", null, null, now).id
        assertEquals(PipelineResult.Done, pipeline.run(tv))
        assertEquals(cookies, media.probes.single().cookiesFile)
        assertFalse(media.probes.single().wantComments)
        assertTrue(comments.calls.isEmpty())
        assertEquals("unavailable", rec(tv).commentsStatus)
        assertEquals(listOf("json", "video"), poster.calls.map { it.kind })
    }

    // ---- F5: a raw /share/ link is resolved before probing ----

    private suspend fun newShareSave(): String =
        repo.create("https://www.instagram.com/share/reel/BAbcShare/", "instagram", null, null, now).id

    @Test fun shareLinkIsResolvedFirstAndUpdatesUrlAndShortcode() = runTest {
        val share = newShareSave()
        resolver.result = "https://www.instagram.com/reel/C9real/?igsh=xyz"
        assertEquals(PipelineResult.Done, pipeline.run(share))
        assertEquals(listOf("https://www.instagram.com/share/reel/BAbcShare/"), resolver.calls)
        val rec = rec(share)
        assertEquals("https://www.instagram.com/reel/C9real/", rec.url)
        assertEquals("C9real", rec.shortcode)
        assertEquals("instagram", rec.platform)
        assertEquals(FakeMediaFetcher.Probe("https://www.instagram.com/reel/C9real/", cookies, false), media.probes.single())
        assertEquals(1, comments.calls.size)                          // it has a shortcode now
        assertEquals("reel_C9real.json", poster.calls[0].fileName)
        assertTrue(poster.calls[1].text!!.endsWith("🔗 https://www.instagram.com/reel/C9real/"))
    }

    @Test fun shareLinkResolveIOExceptionRetries() = runTest {
        val share = newShareSave()
        resolver.error = IOException("Couldn't open the share link")
        assertEquals(PipelineResult.Retry("Network problem, will retry"), pipeline.run(share))
        assertTrue(media.probes.isEmpty())
        assertEquals("https://www.instagram.com/share/reel/BAbcShare/", rec(share).url)
        assertEquals("Network problem, will retry", rec(share).error)
        resolver.error = null
        resolver.result = "https://www.instagram.com/reel/C9real/"
        assertEquals(PipelineResult.Done, pipeline.run(share))
        assertEquals("https://www.instagram.com/reel/C9real/", rec(share).url)
    }

    @Test fun nonShareLinksAreNotResolved() = runTest {
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals(PipelineResult.Done, pipeline.run(newYoutubeSave()))
        assertTrue(resolver.calls.isEmpty())
    }

    @Test fun ytDlpLoginTextOnOtherSitesIsAPlainDownloadRetry() = runTest {
        val yt = newYoutubeSave()
        media.probeError = IOException("ERROR: login required")
        assertEquals(PipelineResult.Retry("Download failed"), pipeline.run(yt))
        assertFalse(pipeline.lastSessionExpired)
    }

    // ---- comments: a network drop is retried, not stored ----

    private val networkDrop = CommentsResult(emptyList(), CommentsStatus.UNAVAILABLE, "network error", false, transient = true)

    @Test fun transientCommentsFailureRetriesWithoutStoringStatus() = runTest {
        comments.result = networkDrop
        assertEquals(PipelineResult.Retry("Network problem, will retry"), pipeline.run(id))
        assertNull(rec().commentsStatus)
        assertNull(rec().commentsJson)
        assertTrue(poster.calls.isEmpty())                            // the JSON waits for the comments
        assertEquals(SaveStatus.COLLECTING, rec().status)
        comments.result = FakeCommentsSource().result                  // the network is back
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals("ok", rec().commentsStatus)
        assertEquals(listOf("nice cut"), SaveDocumentJson.decodeComments(rec().commentsJson!!).map { it.text })
        assertEquals(listOf("nice cut"), SaveDocumentJson.decode(poster.calls[0].content!!).comments.map { it.text })
        assertEquals(1, media.downloads.size)                         // no second download
        assertEquals(2, comments.calls.size)
    }

    @Test fun transientCommentsFailureAtTheCapIsStoredAsUnavailable() = runTest {
        comments.result = networkDrop
        repeat(4) { assertEquals(PipelineResult.Retry("Network problem, will retry"), pipeline.run(id)) }
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals("unavailable", rec().commentsStatus)
        assertEquals(5, comments.calls.size)
        assertEquals(listOf("json", "video"), poster.calls.map { it.kind })
    }

    @Test fun partialCommentsAfterANetworkDropAreStoredWithoutRetry() = runTest {
        comments.result = CommentsResult(
            listOf(CommentDoc("u", "first page", null, null)), CommentsStatus.PARTIAL, "network error", false, transient = true,
        )
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals("partial", rec().commentsStatus)
        assertEquals(1, comments.calls.size)
    }

    @Test fun otherYtDlpErrorRetriesUntilFiveAttemptsThenFails() = runTest {
        media.downloadError = IOException("ERROR: Unable to download webpage: HTTP Error 404")
        repeat(4) { assertEquals(PipelineResult.Retry("Download failed"), pipeline.run(id)) }
        assertEquals(PipelineResult.Failed("Download failed"), pipeline.run(id))
        assertEquals(5, rec().attempts)
        assertEquals(SaveStatus.FAILED, rec().status)
        assertFalse(pipeline.lastSessionExpired)
    }

    // F10: at the cap a retry reason becomes "<reason>. Tap Retry to try again."
    @Test fun networkErrorsRetryUntilTheCapThenSayTapRetry() = runTest {
        poster.failVideo = IOException("Telegram request failed (SocketTimeoutException)")
        repeat(4) { assertEquals(PipelineResult.Retry("Network problem, will retry"), pipeline.run(id)) }
        assertEquals(PipelineResult.Failed("Network problem. Tap Retry to try again."), pipeline.run(id))
        assertEquals("Network problem. Tap Retry to try again.", rec().error)
        assertEquals(SaveStatus.FAILED, rec().status)
        assertEquals(1, poster.calls.count { it.kind == "json" })
    }

    @Test fun telegram5xxAtTheCapSaysTapRetryToo() = runTest {
        poster.failJson = TelegramException(502, "Bad Gateway", null)
        repeat(4) { pipeline.run(id) }
        assertEquals(PipelineResult.Failed("Network problem. Tap Retry to try again."), pipeline.run(id))
    }

    // F10: a manual retry starts the count over, so the save gets its full set of attempts again.
    @Test fun manualRetryResetsTheAttemptsSoTheCapStartsOver() = runTest {
        media.downloadError = IOException("ERROR: Unable to download webpage: HTTP Error 404")
        repeat(5) { pipeline.run(id) }
        assertEquals(SaveStatus.FAILED, rec().status)
        assertTrue(ManualRetry.prepare(repo, id))
        assertEquals(0, rec().attempts)
        repeat(4) { assertEquals(PipelineResult.Retry("Download failed"), pipeline.run(id)) }
        assertEquals(PipelineResult.Failed("Download failed"), pipeline.run(id))
        media.downloadError = null
        assertTrue(ManualRetry.prepare(repo, id))
        assertEquals(PipelineResult.Done, pipeline.run(id))
        assertEquals(1, rec().attempts)
    }

    @Test fun retryKeepsStepStatusWithCuratedError() = runTest {
        poster.failVideoOnce = IOException("net")
        pipeline.run(id)
        assertEquals(SaveStatus.UPLOADING, rec().status)
        assertEquals("Network problem, will retry", rec().error)
        pipeline.run(id)
        assertNull(rec().error)
    }

    @Test fun recordErrorNeverHoldsTheRawExceptionMessage() = runTest {
        val secret = "sessionid=SECRET-COOKIE-123"
        val cases = listOf<suspend () -> Unit>(
            { media.probeError = IOException("ERROR: boom $secret") },
            { media.downloadError = IOException("ERROR: login required $secret") },
            { poster.failJson = IOException("socket closed $secret") },
            { poster.failVideo = IllegalStateException("unexpected $secret") },
        )
        for (setUpFailure in cases) {
            media.probeError = null; media.downloadError = null; poster.failJson = null; poster.failVideo = null
            setUpFailure()
            val save = repo.create("https://www.instagram.com/reel/Xabc/", "instagram", "Xabc", null, now).id
            val result = pipeline.run(save)
            val error = rec(save).error!!
            assertFalse(error, error.contains("SECRET"))
            assertTrue(
                error,
                error in setOf(
                    "Network problem, will retry", "Instagram login needed", "Download failed",
                    "Instagram is limiting requests, will retry",
                ),
            )
            val shown = when (result) {
                is PipelineResult.Retry -> result.reason
                is PipelineResult.Failed -> result.userMessage
                PipelineResult.Done -> ""
            }
            assertFalse(shown, shown.contains("SECRET"))
        }
    }

    private class RecordingRepo(private val d: FakeSaveRepository) : SaveRepository by d {
        val statuses = mutableListOf<SaveStatus>()
        override suspend fun update(record: SaveRecord) {
            statuses += record.status
            d.update(record)
        }
    }
}
