package com.qualityhoarder.ui.setup

import com.qualityhoarder.core.InstagramSession
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class SetupChecksTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After fun tearDown() = server.shutdown()

    private fun keyChecker() = OpenAiKeyChecker(OkHttpClient(), server.url("/"))

    @Test fun validKeyListsModels() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"object":"list","data":[]}"""))
        assertEquals(KeyCheck.VALID, keyChecker().check("sk-test"))
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/v1/models", req.path)
        assertEquals("Bearer sk-test", req.getHeader("Authorization"))
    }

    @Test fun keyIsTrimmed() = runBlocking {
        server.enqueue(MockResponse().setBody("{}"))
        assertEquals(KeyCheck.VALID, keyChecker().check("  sk-test\n"))
        assertEquals("Bearer sk-test", server.takeRequest().getHeader("Authorization"))
    }

    @Test fun unauthorizedKeyIsRejected() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(KeyCheck.REJECTED, keyChecker().check("sk-bad"))
    }

    @Test fun otherStatusesAreUnknown() = runBlocking {
        for (code in listOf(403, 429, 500)) {
            server.enqueue(MockResponse().setResponseCode(code))
            assertEquals("HTTP $code", KeyCheck.UNKNOWN, keyChecker().check("sk-test"))
        }
    }

    @Test fun unreachableServerIsUnknown() = runBlocking {
        val checker = keyChecker()
        server.shutdown()
        assertEquals(KeyCheck.UNKNOWN, checker.check("sk-test"))
    }

    @Test fun keyThatCannotBeAHeaderIsRejectedWithoutARequest() = runBlocking {
        assertEquals(KeyCheck.REJECTED, keyChecker().check("sk-a\nb"))
        assertEquals(KeyCheck.REJECTED, keyChecker().check("   "))
        assertEquals(0, server.requestCount)
    }

    private fun lookup(session: InstagramSession = InstagramSession(mapOf("sessionid" to "S", "ds_user_id" to "123"))) =
        InstagramUsernameLookup.forSession(session, baseUrl = server.url("/"), isInstagramUrl = { true })

    @Test fun usernameComesFromUserInfo() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"user":{"pk":"123","username":"spare.acct"},"status":"ok"}"""))
        assertEquals("spare.acct", lookup().username("123"))
        val req = server.takeRequest()
        assertEquals("/api/v1/users/123/info/", req.path)
        assertEquals("936619743392459", req.getHeader("X-IG-App-ID"))
        assertEquals("sessionid=S; ds_user_id=123", req.getHeader("Cookie"))
    }

    @Test fun lookupFailuresGiveNull() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"user":{"username":"x"}}"""))
        assertNull(lookup().username("123"))
        server.enqueue(MockResponse().setBody("<html>not json</html>"))
        assertNull(lookup().username("123"))
        server.enqueue(MockResponse().setBody("""{"status":"ok"}"""))
        assertNull(lookup().username("123"))
        server.enqueue(MockResponse().setBody("""{"user":{"username":""}}"""))
        assertNull(lookup().username("123"))
    }

    @Test fun unreachableInstagramGivesNull() = runBlocking {
        val l = lookup()
        server.shutdown()
        assertNull(l.username("123"))
    }
}
