package com.qualityhoarder.analysis

import com.qualityhoarder.save.FakeMediaFetcher
import com.qualityhoarder.telegram.RecordingTelegramApi
import com.qualityhoarder.testing.fmt
import com.qualityhoarder.testing.info
import com.qualityhoarder.testing.record
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val api = RecordingTelegramApi()
    private val media = FakeMediaFetcher()
    private var cookieCalls = 0
    private lateinit var cookieFile: File
    private lateinit var dir: File

    private val source by lazy {
        TelegramOrYtDlpVideoSource(api, media, cookies = {
            cookieCalls++
            cookieFile.apply { writeText("# Netscape HTTP Cookie File\n") }
        })
    }

    @Before fun setUp() {
        dir = File(tmp.root, "analysis/save-1-500")
        cookieFile = File(tmp.root, "cookies-analysis.txt")
        api.files["video-file"] = byteArrayOf(1, 2, 3)
    }

    @Test fun aVideoTelegramCanHandBackIsDownloadedFromTelegram() = runTest {
        val f = source.fetch(record(), dir)!!
        assertEquals(File(dir, "video.mp4"), f)
        assertEquals(3L, f.length())
        assertEquals(listOf("video-file"), api.downloads)
        assertTrue(media.probes.isEmpty())
    }

    @Test fun aVideoTooBigForTelegramIsDownloadedAgainWithInstagramCookies() = runTest {
        media.info = info(formats = listOf(fmt("18", 720, 30)))
        val f = source.fetch(record(tooBigToFetchBack = true), dir)!!
        assertTrue(f.isFile)
        assertTrue(api.downloads.isEmpty())
        assertEquals(1, cookieCalls)
        val probe = media.probes.single()
        assertEquals("https://www.instagram.com/reel/C9xYz/", probe.url)
        assertEquals(cookieFile, probe.cookiesFile)
        assertFalse(probe.wantComments)
        val download = media.downloads.single()
        assertEquals("18", download.spec)
        assertEquals(cookieFile, download.cookiesFile)
        assertEquals(dir, download.outDir)
        assertFalse("the cookies file is deleted after use", cookieFile.exists())
    }

    @Test fun aTelegramFailureFallsBackToTheOriginalLink() = runTest {
        api.files.clear()
        assertTrue(source.fetch(record(), dir)!!.isFile)
        assertEquals(1, media.downloads.size)
    }

    @Test fun aSaveWithNoTelegramVideoIsDownloadedAgain() = runTest {
        assertTrue(source.fetch(record(videoFileId = null), dir)!!.isFile)
        assertTrue(api.downloads.isEmpty())
        assertEquals(1, media.downloads.size)
    }

    @Test fun otherSitesGetNoInstagramCookies() = runTest {
        source.fetch(record(platform = "youtube", url = "https://youtu.be/x", videoFileId = null), dir)
        assertEquals(0, cookieCalls)
        assertNull(media.probes.single().cookiesFile)
    }

    @Test fun aLinkThatIsNoLongerAVideoGivesNothing() = runTest {
        media.info = info(isVideo = false)
        assertNull(source.fetch(record(videoFileId = null), dir))
        media.info = info(formats = emptyList())
        assertNull(source.fetch(record(videoFileId = null), dir))
        assertTrue(media.downloads.isEmpty())
        assertFalse(cookieFile.exists())
    }

    @Test fun aFailedDownloadGivesNothingAndDeletesTheCookies() = runTest {
        media.downloadError = IOException("yt-dlp failed")
        assertNull(source.fetch(record(videoFileId = null), dir))
        assertFalse(cookieFile.exists())
    }
}
