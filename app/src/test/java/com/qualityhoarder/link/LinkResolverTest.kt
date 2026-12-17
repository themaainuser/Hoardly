package com.qualityhoarder.link

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
}
