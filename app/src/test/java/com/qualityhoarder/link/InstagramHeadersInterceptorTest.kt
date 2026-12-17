package com.qualityhoarder.link

import com.qualityhoarder.core.InstagramSession
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class InstagramHeadersInterceptorTest {
    private val a = MockWebServer()
    private val b = MockWebServer()
    private val session = InstagramSession(mapOf("sessionid" to "s3cret", "csrftoken" to "t"))

    @Before fun setUp() { a.start(); b.start() }
    @After fun tearDown() { a.shutdown(); b.shutdown() }

    private fun clientWith(isIg: (HttpUrl) -> Boolean) =
        OkHttpClient.Builder().addNetworkInterceptor(InstagramHeadersInterceptor({ session }, isIg)).build()

    @Test fun userAgentAlwaysSetAndCookieSentToInstagramHost() {
        a.enqueue(MockResponse().setBody("ok"))
        clientWith { true }.newCall(Request.Builder().url(a.url("/x")).build()).execute().close()
        val r = a.takeRequest()
        assertEquals(DESKTOP_USER_AGENT, r.getHeader("User-Agent"))
        assertEquals("sessionid=s3cret; csrftoken=t", r.getHeader("Cookie"))
    }

    @Test fun cookieNotSentToNonInstagramHostButUserAgentIs() {
        a.enqueue(MockResponse().setBody("ok"))
        clientWith { false }.newCall(Request.Builder().url(a.url("/x")).build()).execute().close()
        val r = a.takeRequest()
        assertEquals(DESKTOP_USER_AGENT, r.getHeader("User-Agent"))
        assertNull(r.getHeader("Cookie"))
    }

    @Test fun defaultPredicateMatchesOnlyInstagramHosts() {
        a.enqueue(MockResponse().setBody("ok"))
        OkHttpClient.Builder().addNetworkInterceptor(InstagramHeadersInterceptor({ session })).build()
            .newCall(Request.Builder().url(a.url("/x")).build()).execute().close()
        assertNull(a.takeRequest().getHeader("Cookie"))
    }

    @Test fun cookieNotCarriedOnRedirectToAnotherHost() {
        val aPort = a.port
        val c = clientWith { it.port == aPort }
        a.enqueue(MockResponse().setResponseCode(302).setHeader("Location", b.url("/y").toString()))
        b.enqueue(MockResponse().setBody("ok"))
        c.newCall(Request.Builder().url(a.url("/x")).header("Cookie", "leak=1").build()).execute().close()
        assertEquals("sessionid=s3cret; csrftoken=t", a.takeRequest().getHeader("Cookie"))
        assertNull(b.takeRequest().getHeader("Cookie"))
    }
}
