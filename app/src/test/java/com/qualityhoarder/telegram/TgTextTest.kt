package com.qualityhoarder.telegram

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TgTextTest {
    @Test fun escapeHtml() = assertEquals("a &lt;b&gt; &amp; c", TgText.escape("a <b> & c"))

    @Test fun trimNeverSplitsEmoji() {
        val s = "x".repeat(1022) + "😀😀"
        val t = TgText.trim(s, 1024)
        assertTrue(t.length <= 1024)
        assertFalse(Character.isHighSurrogate(t[t.length - 2]) && t.last() == '…')
        assertTrue(t.endsWith("…"))
        assertFalse(Character.isHighSurrogate(t[t.length - 2]))
    }

    @Test fun trimLeavesShortTextAlone() = assertEquals("hello", TgText.trim("hello", 5))

    @Test fun trimCutsWithEllipsis() = assertEquals("hell…", TgText.trim("hello world", 5))

    @Test fun splitRespectsLimitAndTags() {
        val chunks = TgText.split(("<b>para</b> " + "w ".repeat(50) + "\n\n").repeat(200), 4096)
        assertTrue(chunks.all { it.length <= 4096 })
        assertTrue(chunks.all { it.count { c -> c == '<' } % 2 == 0 })
    }

    @Test fun splitPrefersParagraphBreak() {
        val a = "a".repeat(30)
        val b = "b".repeat(30)
        assertEquals(listOf(a, b), TgText.split("$a\n\n$b", 40))
    }

    @Test fun splitNeverCutsEntityOrTag() {
        val text = "x".repeat(8) + "&amp;" + "y".repeat(8) + "<b>z</b>"
        for (max in 10..20) {
            val chunks = TgText.split(text, max)
            assertTrue(chunks.all { it.length <= max })
            assertEquals(text.replace(Regex("</?b>"), ""), chunks.joinToString("").replace(Regex("</?b>"), ""))
            for (c in chunks) {
                assertEquals(c.count { it == '&' }, c.count { it == ';' })
                assertEquals(c.count { it == '<' }, c.count { it == '>' })
            }
        }
    }

    @Test fun splitShortReturnsSingle() = assertEquals(listOf("hi"), TgText.split("hi", 4096))

    @Test fun sanitizeKeepsAllowedEscapesRest() = assertEquals(
        "<b>Hook</b> 1 &lt; 2 &amp; &lt;script&gt;x&lt;/script&gt;",
        TgText.sanitizeHtml("<b>Hook</b> 1 < 2 & <script>x</script>"),
    )

    @Test fun sanitizeClosesUnclosed() = assertEquals("<b>bold</b>", TgText.sanitizeHtml("<b>bold"))

    @Test fun sanitizeKeepsExistingEntities() =
        assertEquals("a &amp; b &lt;c&gt; &#39;", TgText.sanitizeHtml("a &amp; b &lt;c&gt; &#39;"))

    @Test fun sanitizeEscapesBareAmpersand() =
        assertEquals("AT&amp;T &amp;amp", TgText.sanitizeHtml("AT&T &amp"))

    @Test fun sanitizeNestedAllowedTags() = assertEquals(
        "<b>a <i>b</i> c</b>", TgText.sanitizeHtml("<b>a <i>b</i> c</b>"),
    )

    @Test fun sanitizeClosesNestedInReverseOrder() =
        assertEquals("<b><i>x</i></b>", TgText.sanitizeHtml("<b><i>x"))

    @Test fun sanitizeDropsStrayClosingTag() =
        assertEquals("x&lt;/b&gt;", TgText.sanitizeHtml("x</b>"))

    @Test fun sanitizeFixesMisnesting() =
        assertEquals("<b>a<i>b</i></b><i>c</i>", TgText.sanitizeHtml("<b>a<i>b</b>c</i>"))

    @Test fun sanitizeAllowsHttpLink() = assertEquals(
        "<a href=\"https://x.com/a?b=1&amp;c=2\">go</a>",
        TgText.sanitizeHtml("<a href=\"https://x.com/a?b=1&amp;c=2\">go</a>"),
    )

    @Test fun sanitizeRejectsJavascriptLink() = assertEquals(
        "&lt;a href=\"javascript:alert(1)\"&gt;go&lt;/a&gt;",
        TgText.sanitizeHtml("<a href=\"javascript:alert(1)\">go</a>"),
    )

    @Test fun sanitizeEscapesAttributesOnOtherTags() =
        assertEquals("&lt;b onclick=\"x\"&gt;hi&lt;/b&gt;", TgText.sanitizeHtml("<b onclick=\"x\">hi</b>"))

    @Test fun sanitizeLeavesEmojiAlone() = assertEquals("😀 &lt; 🔥", TgText.sanitizeHtml("😀 < 🔥"))
}
