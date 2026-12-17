package com.qualityhoarder.share

import com.qualityhoarder.data.FakeSaveRepository
import com.qualityhoarder.link.InstagramLink
import com.qualityhoarder.link.LinkResolver
import com.qualityhoarder.link.OtherVideoLink
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ShareIntakeTest {
    private val repo = FakeSaveRepository()
    private val requested = mutableListOf<String>()
    private val server = MockWebServer()

    @Before fun setUp() { server.start() }
    @After fun tearDown() { server.shutdown() }

    /** A client whose every call fails with an IOException. */
    private fun failingIntake(): ShareIntake {
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            requested += chain.request().url.toString()
            throw IOException("boom")
        }).build()
        return ShareIntake(LinkResolver(client), repo)
    }

    private val intake = failingIntake()
    private val url = "https://www.instagram.com/reel/ABC123/?igsh=xyz"

    @Test fun noUrl() = runTest { assertEquals(Intake.NoUrl, intake.inspect("hello")) }

    @Test fun nullTextIsNoUrl() = runTest { assertEquals(Intake.NoUrl, intake.inspect(null)) }

    @Test fun alreadySavedDetected() = runTest {
        repo.create("https://www.instagram.com/reel/ABC/", "instagram", "ABC", null, 1)
        assertTrue(intake.inspect("https://instagram.com/reel/ABC/?igsh=1") is Intake.AlreadySaved)
    }

    @Test fun doubleShareCreatesOneRecord() = runTest {
        val l = (intake.inspect(url) as Intake.Ready).link
        intake.save(l, null, 1)
        assertTrue(intake.inspect(url) is Intake.AlreadySaved)
        assertEquals(1, repo.all().size)
    }

    @Test fun savesInstagramPlatformAndShortcode() = runTest {
        val l = (intake.inspect("look $url ok") as Intake.Ready).link
        val r = intake.save(l, "nice", 5)
        assertEquals("instagram", r.platform)
        assertEquals("ABC123", r.shortcode)
        assertEquals("https://www.instagram.com/reel/ABC123/", r.url)
        assertEquals("nice", r.note)
    }

    @Test fun savesHostAsPlatformForOtherVideo() = runTest {
        val l = (intake.inspect("https://www.youtube.com/shorts/abc") as Intake.Ready).link
        assertTrue(l is OtherVideoLink)
        val r = intake.save(l, null, 5)
        assertEquals("www.youtube.com", r.platform)
        assertEquals(null, r.shortcode)
    }

    @Test fun storiesAreRejectedAtIntake() = runTest {
        val result = intake.inspect("https://www.instagram.com/stories/someone/3456789012/?igsh=x")
        assertEquals(Intake.Failed("Stories can't be saved yet"), result)
        assertTrue(repo.all().isEmpty())
        assertEquals(0, requested.size)
    }

    @Test fun unknownInstagramPathIsSavedAsInstagramWithoutShortcode() = runTest {
        val l = (intake.inspect("https://www.instagram.com/tv/XYZ/?igsh=1") as Intake.Ready).link
        assertTrue(l is InstagramLink)
        val r = intake.save(l, null, 5)
        assertEquals("instagram", r.platform)
        assertNull(r.shortcode)
        assertEquals("https://www.instagram.com/tv/XYZ/", r.url)
    }

    @Test fun shareLinkIsResolvedBeforeClassification() = runTest {
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "/reel/RESOLVED1/"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val i = ShareIntake(LinkResolver(OkHttpClient()), repo)
        val ready = i.inspect("see ${server.url("/share/reel/zzz")} ok") as Intake.Ready
        assertTrue(ready.link.url, ready.link.url.endsWith("/reel/RESOLVED1/"))
        assertEquals(2, server.requestCount)
    }

    @Test fun nonShareLinkMakesNoRequest() = runTest {
        intake.inspect(url)
        assertEquals(0, requested.size)
    }

    // ---- F5: a share link that can't be resolved now is saved raw; the pipeline resolves it ----

    @Test fun resolveFailureGivesReadyWithTheRawLink() = runTest {
        val result = intake.inspect("look https://www.instagram.com/share/reel/zzz/?igsh=1 ok")
        assertEquals(Intake.Ready(InstagramLink("https://www.instagram.com/share/reel/zzz/", null)), result)
        assertEquals(1, requested.size)
        val r = intake.save((result as Intake.Ready).link, "note", 5)
        assertEquals("instagram", r.platform)
        assertNull(r.shortcode)
        assertEquals("https://www.instagram.com/share/reel/zzz/", r.url)
    }

    @Test fun unresolvedShareLinkStillGoesThroughTheDuplicateCheck() = runTest {
        repo.create("https://www.instagram.com/share/reel/zzz/", "instagram", null, null, 1)
        assertTrue(intake.inspect("https://www.instagram.com/share/reel/zzz/?igsh=2") is Intake.AlreadySaved)
        assertEquals(1, repo.all().size)
    }

    @Test fun resolvedLinkAlreadySavedIsDetected() = runTest {
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "/reel/RESOLVED1/"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        repo.create(server.url("/reel/RESOLVED1/").toString(), "localhost", null, null, 1)
        val i = ShareIntake(LinkResolver(OkHttpClient()), repo)
        assertTrue(i.inspect(server.url("/share/reel/zzz").toString()) is Intake.AlreadySaved)
    }
}
