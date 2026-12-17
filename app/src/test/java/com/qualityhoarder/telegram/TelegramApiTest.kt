package com.qualityhoarder.telegram

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class TelegramApiTest {
    private val token = "123456:SECRET-TOKEN"
    private lateinit var server: MockWebServer
    private lateinit var api: HttpTelegramApi

    @get:Rule val tmp = TemporaryFolder()

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        api = HttpTelegramApi(token, OkHttpClient(), server.url("/"))
    }

    @After fun tearDown() = server.shutdown()

    private fun msgJson(id: Long) =
        """{"ok":true,"result":{"message_id":$id,"chat":{"id":-100,"type":"channel"},"date":1}}"""

    @Test fun sendVideoPostsMultipart() = runBlocking {
        server.enqueue(MockResponse().setBody(msgJson(42)))
        val f = tmp.newFile("v.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val m = api.sendVideo(
            -100L, f, "cap", 5L,
            listOf(listOf(InlineButton("🔍 Analyze", "an:s1"))), 10, 20, 3,
        )
        assertEquals(42L, m.messageId)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/bot$token/sendVideo", req.path)
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = req.body.readUtf8()
        fun field(name: String): String {
            val marker = "name=\"$name\""
            val i = body.indexOf(marker)
            assertTrue("missing $name", i >= 0)
            val start = body.indexOf("\r\n\r\n", i) + 4
            return body.substring(start, body.indexOf("\r\n", start))
        }
        assertEquals("-100", field("chat_id"))
        assertEquals("cap", field("caption"))
        assertEquals("true", field("supports_streaming"))
        assertEquals("""{"message_id":5,"allow_sending_without_reply":true}""", field("reply_parameters"))
        assertEquals(
            """{"inline_keyboard":[[{"text":"🔍 Analyze","callback_data":"an:s1"}]]}""",
            field("reply_markup"),
        )
        assertEquals("10", field("width"))
        assertEquals("20", field("height"))
        assertEquals("3", field("duration"))
        assertTrue(body.contains("name=\"video\"; filename=\"v.mp4\""))
        assertFalse(body.contains("parse_mode"))
    }

    @Test fun sendMessageRepliesEvenWhenTheTargetWasDeleted() = runBlocking {
        server.enqueue(MockResponse().setBody(msgJson(43)))
        val m = api.sendMessage(
            -100L, "<b>hi</b> & bye", html = true, replyTo = 9L,
            keyboard = listOf(listOf(InlineButton("Just analyze", "idea:s1:none"))),
        )
        assertEquals(43L, m.messageId)
        val req = server.takeRequest()
        assertEquals("/bot$token/sendMessage", req.path)
        val form = req.body.readUtf8().split('&').associate {
            it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        assertEquals("-100", form["chat_id"])
        assertEquals("<b>hi</b> & bye", form["text"])
        assertEquals("HTML", form["parse_mode"])
        assertEquals("""{"message_id":9,"allow_sending_without_reply":true}""", form["reply_parameters"])
        assertEquals("""{"inline_keyboard":[[{"text":"Just analyze","callback_data":"idea:s1:none"}]]}""", form["reply_markup"])
    }

    @Test fun rateLimitThrowsWithoutToken() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(429).setBody(
                """{"ok":false,"error_code":429,"description":"Too Many Requests","parameters":{"retry_after":7}}""",
            ),
        )
        try {
            api.sendMessage(-100L, "hi", html = false, replyTo = null)
            fail("expected exception")
        } catch (e: TelegramException) {
            assertEquals(429, e.code)
            assertEquals(7, e.retryAfterSec)
            assertEquals("Too Many Requests", e.description)
            assertFalse(e.message!!.contains(token))
        }
    }

    @Test fun networkFailureNeverLeaksToken() = runBlocking {
        val dead = MockWebServer().also { it.start() }
        val url = dead.url("/")
        dead.shutdown()
        val a = HttpTelegramApi(token, OkHttpClient(), url)
        try {
            a.getMe()
            fail("expected exception")
        } catch (e: IOException) {
            var t: Throwable? = e
            while (t != null) {
                assertFalse("leak in ${t.message}", (t.message ?: "").contains(token))
                t = t.cause
            }
        }
    }

    @Test fun malformedBodyNeverLeaksToken() = runBlocking {
        server.enqueue(MockResponse().setBody("not json"))
        try {
            api.getMe()
            fail("expected exception")
        } catch (e: IOException) {
            var t: Throwable? = e
            while (t != null) {
                assertFalse((t.message ?: "").contains(token))
                t = t.cause
            }
        }
    }

    @Test fun getUpdatesSendsParamsAndParsesInaccessibleCallback() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"result":[{"update_id":9,"callback_query":{"id":"cb1","from":{"id":7,"is_bot":false,"username":"me"},
                "message":{"message_id":3,"chat":{"id":-100,"type":"channel"},"date":0},"data":"an:s1"},"future_field":1}]}""",
            ),
        )
        val ups = api.getUpdates(10L, 25, listOf("message", "callback_query"))
        val req = server.takeRequest()
        assertEquals("/bot$token/getUpdates", req.path)
        val body = req.body.readUtf8()
        assertTrue(body, body.contains("offset=10"))
        assertTrue(body, body.contains("timeout=25"))
        assertTrue(body, body.contains("allowed_updates=" + java.net.URLEncoder.encode("""["message","callback_query"]""", "UTF-8")))
        assertEquals(1, ups.size)
        val cb = ups[0].callbackQuery!!
        assertEquals(9L, ups[0].updateId)
        assertEquals("an:s1", cb.data)
        assertEquals(0L, cb.message!!.date)
        assertTrue(cb.message!!.isInaccessible)
        assertNull(cb.message!!.text)
    }

    @Test fun downloadFileWritesBytes() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"file_id":"f","file_size":3,"file_path":"docs/a.json"}}"""))
        server.enqueue(MockResponse().setBody("abc"))
        val dest = tmp.newFile("out.json")
        val out = api.downloadFile("f", dest)
        assertEquals("abc", out.readText())
        assertEquals("/bot$token/getFile", server.takeRequest().path)
        val get = server.takeRequest()
        assertEquals("GET", get.method)
        assertEquals("/file/bot$token/docs/a.json", get.path)
    }

    @Test fun downloadFileRejectsTooBig() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"file_id":"f","file_size":100,"file_path":"docs/a.json"}}"""))
        val dest = tmp.newFile("out2.json")
        try {
            api.downloadFile("f", dest, maxBytes = 50)
            fail("expected exception")
        } catch (e: IOException) {
            assertFalse(e.message!!.contains(token))
        }
        assertEquals(1, server.requestCount)
    }
}
