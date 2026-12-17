package com.qualityhoarder.instagram

import com.qualityhoarder.core.InstagramSession
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InstagramCommentsTest {
    private lateinit var server: MockWebServer
    private var delays = 0
    private val session = InstagramSession(mapOf("sessionid" to "SID", "csrftoken" to "CSRF", "ds_user_id" to "9"))

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private fun fixture(n: String) =
        javaClass.classLoader!!.getResource("fixtures/$n")!!.readText(Charsets.UTF_8)

    private fun client(s: InstagramSession = session) =
        InstagramCommentsClient(OkHttpClient(), s, server.url("/")) { delays++ }

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun fetchesTwoPagesUpTo50() = runBlocking {
        server.enqueue(json(fixture("ig_comments_page1.json")))
        server.enqueue(json(fixture("ig_comments_page2.json")))
        val r = client().fetch("123", 50)
        assertEquals(50, r.comments.size)
        assertEquals(CommentsStatus.OK, r.status)
        assertEquals(1, delays)
        val (cs, next) = InstagramCommentsParser.parse(fixture("ig_comments_page1.json"))
        assertEquals(30, cs.size)
        val r1 = server.takeRequest()
        val r2 = server.takeRequest()
        assertTrue(r1.path!!.startsWith("/api/v1/media/123/comments/?can_support_threading=true&permalink_enabled=false"))
        assertFalse(r1.path!!.contains("min_id"))
        assertEquals(next, r2.requestUrl!!.queryParameter("min_id"))
        for (r in listOf(r1, r2)) {
            assertEquals("936619743392459", r.getHeader("X-IG-App-ID"))
            assertEquals("CSRF", r.getHeader("X-CSRFToken"))
            assertEquals("XMLHttpRequest", r.getHeader("X-Requested-With"))
            assertEquals("https://www.instagram.com/", r.getHeader("Referer"))
            assertEquals(InstagramCommentsClient.USER_AGENT, r.getHeader("User-Agent"))
            assertTrue(r.getHeader("Cookie")!!.contains("sessionid=SID"))
        }
        assertEquals("user_1", r.comments[0].username)
        assertEquals("2024-12-17T01:47:40Z", r.comments[0].postedAt)
    }

    @Test fun truncatesToLimit() = runBlocking {
        server.enqueue(json(fixture("ig_comments_page1.json")))
        val r = client().fetch("123", 10)
        assertEquals(10, r.comments.size)
        assertEquals(CommentsStatus.OK, r.status)
        assertEquals(0, delays)
        assertEquals(1, server.requestCount)
    }

    @Test fun stopsWhenNoMorePages() = runBlocking {
        server.enqueue(json(fixture("ig_comments_page2.json")))
        val r = client().fetch("123", 50)
        assertEquals(25, r.comments.size)
        assertEquals(CommentsStatus.OK, r.status)
        assertEquals(1, server.requestCount)
    }

    @Test fun partialOnSecondPageError() = runBlocking {
        server.enqueue(json(fixture("ig_comments_page1.json")))
        server.enqueue(MockResponse().setResponseCode(500).setBody("secret body SID"))
        val r = client().fetch("123", 50)
        assertEquals(30, r.comments.size)
        assertEquals(CommentsStatus.PARTIAL, r.status)
        assertEquals("http 500", r.reason)
        assertFalse(r.sessionExpired)
    }

    @Test fun unavailableOnFirstPageError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        val r = client().fetch("123", 50)
        assertEquals(0, r.comments.size)
        assertEquals(CommentsStatus.UNAVAILABLE, r.status)
        assertEquals("http 500", r.reason)
        assertFalse(r.transient)
    }

    @Test fun networkFailureIsTransient() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        // No OkHttp-level retry, so the single disconnect is the whole outcome.
        val noRetry = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
        val r = InstagramCommentsClient(noRetry, session, server.url("/")) { delays++ }.fetch("123", 50)
        assertEquals(CommentsStatus.UNAVAILABLE, r.status)
        assertEquals("network error", r.reason)
        assertTrue(r.transient)
        assertFalse(r.sessionExpired)
    }

    @Test fun loginRedirectMeansExpired() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/accounts/login/"))
        val r = client().fetch("123", 50)
        assertEquals(CommentsStatus.UNAVAILABLE, r.status)
        assertTrue(r.sessionExpired)
        assertEquals(1, server.requestCount)
    }

    @Test fun loginRequiredJsonMeansExpired() = runBlocking {
        server.enqueue(json("""{"message":"login_required","require_login":true,"status":"fail"}"""))
        val r = client().fetch("123", 50)
        assertEquals(CommentsStatus.UNAVAILABLE, r.status)
        assertTrue(r.sessionExpired)
    }

    @Test fun zeroCommentsIsOk() = runBlocking {
        server.enqueue(json("""{"comments":[],"status":"ok"}"""))
        val r = client().fetch("123", 50)
        assertTrue(r.comments.isEmpty())
        assertEquals(CommentsStatus.OK, r.status)
        assertNull(r.reason)
    }

    @Test fun notLoggedInMakesNoRequest() = runBlocking {
        val r = client(InstagramSession(emptyMap())).fetch("123", 50)
        assertEquals(CommentsStatus.UNAVAILABLE, r.status)
        assertTrue(r.sessionExpired)
        assertEquals(0, server.requestCount)
    }

    @Test fun emptyCsrfOmitsHeader() = runBlocking {
        server.enqueue(json("""{"comments":[]}"""))
        client(InstagramSession(mapOf("sessionid" to "SID", "csrftoken" to ""))).fetch("123", 5)
        assertNull(server.takeRequest().getHeader("X-CSRFToken"))
    }

    @Test fun garbageBodyIsBadResponse() = runBlocking {
        server.enqueue(json("<html>nope</html>"))
        val r = client().fetch("123", 5)
        assertEquals(CommentsStatus.UNAVAILABLE, r.status)
        assertEquals("bad response", r.reason)
    }

    @Test fun emptyPageWithCursorStops() = runBlocking {
        server.enqueue(json("""{"comments":[],"next_min_id":"abc"}"""))
        val r = client().fetch("123", 50)
        assertEquals(CommentsStatus.OK, r.status)
        assertTrue(r.comments.isEmpty())
        assertEquals(1, server.requestCount)
    }

    @Test fun repeatedCursorStops() = runBlocking {
        val body = """{"comments":[{"text":"a","user":{"username":"u"},"created_at":1734400000}],"next_min_id":"same"}"""
        repeat(5) { server.enqueue(json(body)) }
        val r = client().fetch("123", 50)
        assertEquals(CommentsStatus.OK, r.status)
        assertEquals(2, r.comments.size)
        assertEquals(2, server.requestCount)
    }

    @Test fun pageCountIsCapped() = runBlocking {
        var n = 0
        repeat(10) {
            n++
            server.enqueue(json("""{"comments":[{"text":"a$n","user":{"username":"u"}}],"next_min_id":"c$n"}"""))
        }
        val r = client().fetch("123", 10)
        assertEquals(CommentsStatus.OK, r.status)
        assertEquals(3, server.requestCount)
    }
}