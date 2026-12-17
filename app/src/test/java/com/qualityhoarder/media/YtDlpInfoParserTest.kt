package com.qualityhoarder.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpInfoParserTest {
    private fun fixture(name: String): String =
        javaClass.getResource("/fixtures/$name")!!.readText()

    @Test fun parsesReel() {
        val i = YtDlpInfoParser.parse(fixture("ytdlp_instagram_reel.json"))
        assertTrue(i.isVideo); assertNotNull(i.uploader); assertTrue(i.formats.isNotEmpty())
        assertEquals("someone", i.uploader)
        assertEquals(27, i.durationSec)
        assertEquals(12034L, i.likeCount)
        assertEquals(1796925780L, i.timestampSec)
        assertEquals(1080, i.width); assertEquals(1920, i.height)
    }

    @Test fun estBytesFallbacks() {
        val f = YtDlpInfoParser.parse(fixture("ytdlp_instagram_reel.json")).formats.associateBy { it.id }
        assertEquals(9930000L, f["dash-video-1080"]!!.estBytes)          // filesize
        assertEquals(2190000L, f["dash-video-540"]!!.estBytes)           // filesize_approx
        // tbr 1250 kbit/s * 27.4 s / 8 * 1000
        assertEquals((1250.0 * 27.4 / 8 * 1000).toLong(), f["dash-video-720"]!!.estBytes)
    }

    @Test fun streamFlags() {
        val f = YtDlpInfoParser.parse(fixture("ytdlp_instagram_reel.json")).formats.associateBy { it.id }
        assertTrue(f["progressive-720"]!!.hasVideo && f["progressive-720"]!!.hasAudio)
        assertTrue(f["dash-video-720"]!!.hasVideo && !f["dash-video-720"]!!.hasAudio)
        assertTrue(!f["dash-audio-high"]!!.hasVideo && f["dash-audio-high"]!!.hasAudio)
        assertEquals(1280, f["progressive-720"]!!.height)
    }

    @Test fun codecsAndAudioBitrateAreParsed() {
        val f = YtDlpInfoParser.parse(fixture("ytdlp_instagram_reel.json")).formats.associateBy { it.id }
        assertEquals("avc1.640028", f["dash-video-1080"]!!.vcodec)
        assertEquals("none", f["dash-video-1080"]!!.acodec)
        assertEquals("mp4a.40.2", f["dash-audio-high"]!!.acodec)
        assertEquals(128.0, f["dash-audio-high"]!!.abr!!, 0.001)      // audio-only: falls back to tbr
        assertNull(f["dash-video-1080"]!!.abr)
        val explicit = YtDlpInfoParser.parse(
            """{"formats":[{"format_id":"140","ext":"m4a","vcodec":"none","acodec":"mp4a.40.2","abr":129.5,"tbr":130.1}]}""",
        ).formats.single()
        assertEquals(129.5, explicit.abr!!, 0.001)
    }

    @Test fun imagePostIsNotVideo() =
        assertFalse(YtDlpInfoParser.parse(fixture("ytdlp_image_post.json")).isVideo)

    @Test fun topLevelCodecWithoutFormatsIsOneMuxedFormat() {
        val i = YtDlpInfoParser.parse(
            """{"id":"x","ext":"mp4","vcodec":"avc1","acodec":"aac","height":720,"filesize":1000,"format_id":"best"}""",
        )
        assertTrue(i.isVideo); assertEquals(1, i.formats.size)
        assertTrue(i.formats[0].hasVideo && i.formats[0].hasAudio)
    }

    // ---- F3: the uploader is the @handle, not the display name ----

    @Test fun instagramHandleIsTheChannelNotTheFullName() {
        // Real yt-dlp: uploader is the full name, channel the username, uploader_id the numeric id.
        assertEquals("someone", YtDlpInfoParser.parse(fixture("ytdlp_instagram_reel.json")).uploader)
        assertEquals(
            "real_user",
            YtDlpInfoParser.parse(
                """{"extractor_key":"Instagram","uploader":"Real Name","channel":"real_user","uploader_id":"42"}""",
            ).uploader,
        )
    }

    @Test fun youtubeHandleIsTheUploaderIdWithoutTheAt() {
        assertEquals("trickchannel", YtDlpInfoParser.parse(fixture("ytdlp_youtube_short.json")).uploader)
        assertEquals(
            "plain",
            YtDlpInfoParser.parse("""{"extractor_key":"Youtube","uploader":"Display","uploader_id":"plain"}""").uploader,
        )
    }

    @Test fun otherSitesFallBackFromUploaderToChannelToUploaderId() {
        assertEquals("up", YtDlpInfoParser.parse("""{"uploader":"up","channel":"ch","uploader_id":"u1"}""").uploader)
        assertEquals("ch", YtDlpInfoParser.parse("""{"channel":"ch","uploader_id":"u1"}""").uploader)
        assertEquals("u1", YtDlpInfoParser.parse("""{"uploader_id":"u1"}""").uploader)
    }

    @Test fun blankValuesAreTreatedAsMissing() {
        assertEquals("u1", YtDlpInfoParser.parse("""{"uploader":"  ","channel":"","uploader_id":"u1"}""").uploader)
        assertNull(YtDlpInfoParser.parse("""{"uploader":" ","channel":"","uploader_id":""}""").uploader)
        assertNull(YtDlpInfoParser.parse("""{"extractor_key":"Instagram","uploader":"Full Name","channel":" "}""").uploader)
        assertNull(YtDlpInfoParser.parse("""{"extractor_key":"Youtube","uploader":"Display","uploader_id":"@"}""").uploader)
    }

    @Test fun shortsCommentsCappedTopLevel() {
        val i = YtDlpInfoParser.parse(fixture("ytdlp_youtube_short.json"), commentLimit = 3)
        assertEquals(3, i.comments.size)
        assertEquals(listOf("@alice", "@bob", "@dave"), i.comments.map { it.username })
    }

    @Test fun commentsMapFields() {
        val c = YtDlpInfoParser.parse(fixture("ytdlp_youtube_short.json")).comments
        assertEquals(5, c.size) // replies dropped
        assertEquals("wow", c[0].text)
        assertEquals(40L, c[0].likeCount)
        assertEquals(20, c[0].postedAt!!.length)
        assertEquals(java.time.Instant.ofEpochSecond(1796100000).toString(), c[0].postedAt)
    }

    @Test fun timestampIsIsoUtc() {
        val c = YtDlpInfoParser.parse(
            """{"comments":[{"author":"a","text":"t","timestamp":0},{"author":"b","text":"u"}]}""",
        ).comments
        assertEquals("1970-01-01T00:00:00Z", c[0].postedAt)
        assertNull(c[1].postedAt)
    }
}
