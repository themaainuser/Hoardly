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

    private fun FormatChoice_pick(f: List<MediaFormat>) = FormatSelector.choose(f) as FormatChoice.Pick
}
