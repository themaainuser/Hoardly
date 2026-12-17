package com.qualityhoarder.save

import com.qualityhoarder.core.InstagramSession
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.instagram.CommentsStatus
import com.qualityhoarder.instagram.InstagramCommentsClient
import com.qualityhoarder.link.LinkParser
import com.qualityhoarder.telegram.HttpTelegramApi
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChannelPosterTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private lateinit var poster: TelegramChannelPoster

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        poster = TelegramChannelPoster(HttpTelegramApi("1:T", OkHttpClient(), server.url("/")), -100L)
    }

    @After fun tearDown() = server.shutdown()

    private fun ok(result: String) = MockResponse().setBody("""{"ok":true,"result":$result}""")

    @Test fun postJsonSendsDocumentAndReturnsItsFileId() = runBlocking {
        server.enqueue(ok("""{"message_id":7,"chat":{"id":-100,"type":"channel"},"date":1,"document":{"file_id":"DOC"}}"""))
        val f = tmp.newFile("x.json").apply { writeText("{}") }
        assertEquals(Posted(7, "DOC"), poster.postJson(f, "reel_C9xYz.json"))
        val req = server.takeRequest()
        assertTrue(req.path!!.endsWith("/sendDocument"))
        assertTrue(req.body.readUtf8().contains("filename=\"reel_C9xYz.json\""))
    }

    @Test fun postVideoRepliesToJsonWithAnalyzeButton() = runBlocking {
        server.enqueue(ok("""{"message_id":8,"chat":{"id":-100,"type":"channel"},"date":1,"video":{"file_id":"VID"}}"""))
        val f = tmp.newFile("video.mp4").apply { writeBytes(byteArrayOf(1)) }
        assertEquals(Posted(8, "VID"), poster.postVideo(f, "cap", 7, "save-1", 1080, 1920, 27))
        val req = server.takeRequest()
        assertTrue(req.path!!.endsWith("/sendVideo"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("""{"message_id":7,"allow_sending_without_reply":true}"""))
        assertTrue(body.contains("""{"inline_keyboard":[[{"text":"🔍 Analyze","callback_data":"an:save-1"}]]}"""))
    }

    @Test fun postTextWithButtonIsPlainTextReplyWithButton() = runBlocking {
        server.enqueue(ok("""{"message_id":9,"chat":{"id":-100,"type":"channel"},"date":1}"""))
        assertEquals(Posted(9, null), poster.postTextWithButton("a <b> & c", 7, "save-1"))
        val form = server.takeRequest().body.readUtf8()
        assertFalse(form.contains("parse_mode"))
        assertTrue(form.contains("reply_markup="))
        assertTrue(java.net.URLDecoder.decode(form, "UTF-8").contains("\"callback_data\":\"an:save-1\""))
    }

    @Test fun instagramCommentsSourceUsesThePkOfTheShortcode() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"comments":[{"text":"hi","user":{"username":"u"}}]}"""))
        val client = InstagramCommentsClient(
            OkHttpClient(), InstagramSession(mapOf("sessionid" to "S", "csrftoken" to "C")), server.url("/"),
        ) {}
        val r = InstagramCommentsSource(client).fetch(save("C9xYz"), 50)
        assertEquals(CommentsStatus.OK, r.status)
        assertTrue(server.takeRequest().path!!.startsWith("/api/v1/media/${LinkParser.shortcodeToPk("C9xYz")}/comments/"))
    }

    @Test fun instagramCommentsSourceWithoutUsableShortcodeIsUnavailable() = runBlocking {
        val client = InstagramCommentsClient(OkHttpClient(), InstagramSession(mapOf("sessionid" to "S")), server.url("/")) {}
        val source = InstagramCommentsSource(client)
        assertEquals(CommentsStatus.UNAVAILABLE, source.fetch(save(null), 50).status)
        assertEquals(CommentsStatus.UNAVAILABLE, source.fetch(save("bad*code"), 50).status)
        assertEquals(0, server.requestCount)
    }

    private fun save(shortcode: String?) = SaveRecord(
        id = "save-1", url = "https://www.instagram.com/reel/x/", platform = "instagram",
        shortcode = shortcode, note = null, savedAt = 0L,
    )
}
