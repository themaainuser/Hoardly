package com.qualityhoarder.save

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionFormatterTest {
    @Test fun captionOmitsEmptyLines() = assertEquals("👤 @someone\n🔗 https://x/y",
        CaptionFormatter.build(note = null, uploader = "someone", caption = "", url = "https://x/y"))

    @Test fun captionTrimsReelCaptionFirst() {
        val c = CaptionFormatter.build("my note", "u", "z".repeat(5000), "https://x/y")
        assertTrue(c.length <= 1024); assertTrue(c.startsWith("💡 my note\n👤 @u\n📝 ")); assertTrue(c.endsWith("🔗 https://x/y"))
    }

    @Test fun whitespaceOnlyValuesOmitted() =
        assertEquals("🔗 https://x/y", CaptionFormatter.build("  ", " \n", "\t", "https://x/y"))

    @Test fun shortCaptionKeptWhole() = assertEquals("📝 hi <&>\n🔗 u",
        CaptionFormatter.build(null, null, "hi <&>", "u"))

    @Test fun neverSplitsEmoji() {
        val c = CaptionFormatter.build(null, null, "😀".repeat(2000), "https://x/y", max = 100)
        assertTrue(c.length <= 100)
        c.forEachIndexed { i, ch -> if (Character.isHighSurrogate(ch)) assertTrue(Character.isLowSurrogate(c[i + 1])) }
    }

    @Test fun hugeNoteStillFitsMax() {
        val c = CaptionFormatter.build("n".repeat(3000), "u", "cap", "https://x/y", max = 1024)
        assertTrue(c.length <= 1024)
        assertTrue(c.endsWith("🔗 https://x/y"))
    }
}
