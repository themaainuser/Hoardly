package com.qualityhoarder.media

import com.qualityhoarder.testing.aOnly
import com.qualityhoarder.testing.fmt
import com.qualityhoarder.testing.vOnly
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatSelectorTest {
    @Test fun picksBestUnder20() {
        val f = listOf(fmt("a", 1080, 30), fmt("b", 720, 12), fmt("c", 480, 6))
        assertEquals(FormatChoice.Pick("b", 12L shl 20, false), FormatSelector.choose(f))
    }

    @Test fun combinesVideoOnlyAndAudioOnly() {
        val f = listOf(vOnly("v1", 720, 14), aOnly("a1", 3), fmt("p", 360, 4))
        val c = FormatSelector.choose(f) as FormatChoice.Pick
        assertEquals("v1+a1", c.spec)
        assertEquals(17L shl 20, c.estBytes)
    }

    @Test fun pairUsesSmallestAudio() {
        val f = listOf(vOnly("v1", 720, 10), aOnly("big", 5), aOnly("small", 1))
        assertEquals("v1+small", (FormatChoice_pick(f)).spec)
    }

    @Test fun fallsBackUnder50() {
        val c = FormatSelector.choose(listOf(fmt("big", 1080, 35)))
        assertEquals(FormatChoice.Pick("big", 35L shl 20, true), c)
    }

    @Test fun noneWhenAllTooBig() =
        assertEquals(FormatChoice.None, FormatSelector.choose(listOf(fmt("huge", 1080, 80))))

    @Test fun unknownSizeIsLastResort() {
        val c = FormatSelector.choose(listOf(fmt("unk", 1080, null), fmt("s", 360, 5)))
        assertEquals("s", (c as FormatChoice.Pick).spec)
    }

    @Test fun unknownSizeUsedWhenNothingKnownFitsAndIsFlagged() {
        val c = FormatSelector.choose(listOf(fmt("unk", 1080, null), fmt("huge", 720, 80))) as FormatChoice.Pick
        assertEquals("unk", c.spec)
        assertEquals(true, c.tooBigToFetchBack)
    }

    @Test fun mp4PreferredAtSameHeight() {
        val webm = fmt("w", 720, 5).copy(ext = "webm")
        assertEquals("m", (FormatSelector.choose(listOf(webm, fmt("m", 720, 9))) as FormatChoice.Pick).spec)
    }

    @Test fun smallerSizeWinsAtSameHeightAndExt() {
        assertEquals("s", (FormatSelector.choose(listOf(fmt("l", 720, 9), fmt("s", 720, 5))) as FormatChoice.Pick).spec)
    }

    @Test fun audioOnlyAloneIsNone() =
        assertEquals(FormatChoice.None, FormatSelector.choose(listOf(aOnly("a", 1))))

    @Test fun videoOnlyWithoutAudioTrackIsPickedAlone() {
        assertEquals("v", FormatChoice_pick(listOf(vOnly("v", 720, 5))).spec)
    }

    // ---- F4: H.264 video and AAC audio ----

    private val avc1 = "avc1.640028"
    private val av01 = "av01.0.08M.08"
    private val mb = 1L shl 20

    private fun audio(id: String, bytes: Long, abr: Double, acodec: String = "mp4a.40.2", ext: String = "m4a") =
        MediaFormat(id, ext, hasVideo = false, hasAudio = true, height = null, estBytes = bytes, acodec = acodec, abr = abr)

    private fun video(id: String, bytes: Long, vcodec: String = avc1, height: Int = 1080) =
        MediaFormat(id, "mp4", hasVideo = true, hasAudio = false, height = height, estBytes = bytes, vcodec = vcodec)

    @Test fun avc1BeatsASmallerAv01AtTheSameHeight() {
        val pairs = listOf(vOnly("av1", 1080, 6, av01), vOnly("h264", 1080, 9, avc1), aOnly("a", 1, "mp4a.40.2", 128.0))
        assertEquals("h264+a", FormatChoice_pick(pairs).spec)
        val muxed = listOf(fmt("av1", 720, 5, av01), fmt("h264", 720, 9, avc1))
        assertEquals("h264", FormatChoice_pick(muxed).spec)
    }

    @Test fun otherMp4BeatsNonMp4WhenThereIsNoH264() {
        val webm = vOnly("vp9", 720, 3, "vp9").copy(ext = "webm")
        assertEquals("av1+a", FormatChoice_pick(listOf(webm, vOnly("av1", 720, 5, av01), aOnly("a", 1))).spec)
    }

    @Test fun aac128BeatsA48kbpsTrackWhenThePairFitsUnder20Mb() {
        val f = listOf(video("v", 10 * mb), audio("139", 1 * mb, 48.0), audio("140", 2 * mb, 128.0))
        assertEquals(FormatChoice.Pick("v+140", 12 * mb, false), FormatSelector.choose(f))
    }

    @Test fun audioUpgradeNeverPushesThePairOutOfThe20MbTier() {
        val f = listOf(video("v", 19 * mb), audio("139", mb / 2, 48.0), audio("140", 2 * mb, 128.0))
        val pick = FormatChoice_pick(f)
        assertEquals("v+139", pick.spec)
        assertEquals(false, pick.tooBigToFetchBack)
    }

    @Test fun inThe50MbTierTheBestAudioThatStaysUnder50MbIsUsed() {
        val f = listOf(video("v", 30 * mb), audio("139", mb, 48.0), audio("140", 2 * mb, 128.0))
        assertEquals(FormatChoice.Pick("v+140", 32 * mb, true), FormatSelector.choose(f))
    }

    @Test fun aacIsPreferredOverOpusAndBitrateIsCappedAt160() {
        val f = listOf(
            video("v", 5 * mb),
            audio("251", mb, 150.0, acodec = "opus", ext = "webm"),
            audio("140", 2 * mb, 128.0),
            audio("141", 3 * mb, 256.0),
            audio("139", mb / 2, 48.0),
        )
        assertEquals("v+140", FormatChoice_pick(f).spec)
    }

    @Test fun youtubeFixturePicksH264AndAac() {
        val json = javaClass.getResource("/fixtures/ytdlp_youtube_short.json")!!.readText()
        assertEquals("136+140", FormatChoice_pick(YtDlpInfoParser.parse(json).formats).spec)
    }

    private fun FormatChoice_pick(f: List<MediaFormat>) = FormatSelector.choose(f) as FormatChoice.Pick
}
