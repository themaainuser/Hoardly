package com.qualityhoarder.link

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.io.IOException
import org.junit.Before
import org.junit.Test

class LinkResolverTest {
    private lateinit var server: MockWebServer
    private val resolver = LinkResolver(OkHttpClient())

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    @Test fun followsShareRedirect() = runTest {
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "/reel/ABC/"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val result = resolver.resolve(server.url("/share/reel/xyz").toString())
        assertTrue(result, result.endsWith("/reel/ABC/"))
    }

    @Test fun nonShareUrlUnchangedWithoutRequest() = runTest {
        val url = server.url("/reel/ABC/").toString()
        assertEquals(url, resolver.resolve(url))
        assertEquals(0, server.requestCount)
    }

    private suspend fun assertFails(r: LinkResolver) {
        try { r.resolve(server.url("/share/reel/xyz").toString()); fail("expected IOException") }
        catch (e: IOException) {
            assertEquals("Couldn't open the share link", e.message)
            assertFalse(e.message!!.contains("http"))
        }
    }

    @Test fun loginRedirectFails() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/accounts/login/?next=/reel/ABC/"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("login"))
        assertFails(resolver)
    }

    @Test fun nonSuccessResponseFails() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        assertFails(resolver)
    }

    @Test fun followsRedirectEvenIfClientDoesNot() = runTest {
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "/reel/ABC/"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val result = LinkResolver(OkHttpClient.Builder().followRedirects(false).build())
            .resolve(server.url("/share/reel/xyz").toString())
        assertTrue(result, result.endsWith("/reel/ABC/"))
    }
}
