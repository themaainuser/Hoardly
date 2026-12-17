package com.qualityhoarder.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkParserTest {
    @Test fun firstUrlIgnoresSurroundingText() = assertEquals(
        "https://www.instagram.com/reel/ABC123/?igsh=xyz",
        LinkParser.firstUrl("Check this 🔥 https://www.instagram.com/reel/ABC123/?igsh=xyz more text"))
    @Test fun firstUrlNullWhenNone() = assertNull(LinkParser.firstUrl("no link here"))
    @Test fun firstUrlNullForNullInput() = assertNull(LinkParser.firstUrl(null))
    @Test fun classifiesReelAndStripsQuery() = assertEquals(
        InstagramLink("https://www.instagram.com/reel/ABC123/", "ABC123"),
        LinkParser.classify("http://instagram.com/reels/ABC123?igsh=xyz&utm_source=ig"))
    @Test fun classifiesPostPath() = assertEquals("XYZ", (LinkParser.classify("https://www.instagram.com/p/XYZ/") as InstagramLink).shortcode)
    @Test fun classifiesUserPrefixedReel() = assertEquals("ABC", (LinkParser.classify("https://www.instagram.com/someone/reel/ABC/") as InstagramLink).shortcode)
    @Test fun classifiesShorts() = assertEquals(
        OtherVideoLink("https://www.youtube.com/shorts/dQw4w9WgXcQ", "www.youtube.com"),
        LinkParser.classify("https://www.youtube.com/shorts/dQw4w9WgXcQ?si=abc"))
    @Test fun youtubeKeepsOnlyV() = assertEquals(
        "https://www.youtube.com/watch?v=abc",
        LinkParser.classify("https://www.youtube.com/watch?v=abc&t=5&si=q")?.url)
    @Test fun nonUrlIsNull() = assertNull(LinkParser.classify("not a url"))
    @Test fun nonHttpIsNull() = assertNull(LinkParser.classify("ftp://example.com/x"))
    @Test fun pkFromShortcode() {
        assertEquals("0", LinkParser.shortcodeToPk("A")); assertEquals("1", LinkParser.shortcodeToPk("B"))
        assertEquals("64", LinkParser.shortcodeToPk("BA")); assertEquals("4096", LinkParser.shortcodeToPk("BAA"))
        assertEquals("63", LinkParser.shortcodeToPk("_"))
        assertEquals(LinkParser.shortcodeToPk("BAAAAAAAAAA"), LinkParser.shortcodeToPk("BAAAAAAAAAAzzzz"))
    }
    @Test fun unknownHostKeepsQueryDropsFragment() = assertEquals(
        "https://www.facebook.com/watch/?v=123",
        LinkParser.classify("https://www.facebook.com/watch/?v=123#frag")?.url)
    @Test fun unresolvedShareLinkIsNotInstagramLink() =
        assertTrue(LinkParser.classify("https://www.instagram.com/share/reel/xyz") is OtherVideoLink)
    @Test fun reelsAudioIsNotInstagramLink() =
        assertTrue(LinkParser.classify("https://www.instagram.com/reels/audio/123/") is OtherVideoLink)
}
