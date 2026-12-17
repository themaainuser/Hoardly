package com.qualityhoarder.telegram

/** Pure text helpers for Telegram captions and HTML messages. Lengths are UTF-16 code units. */
object TgText {
    private val ALLOWED = setOf("b", "strong", "i", "em", "u", "s", "code", "pre", "blockquote")
    private val SIMPLE_TAG = Regex("^<(/?)([a-zA-Z]+)>")
    private val LINK_OPEN = Regex("^<a href=\"(https?://[^\"<>]*)\">", RegexOption.IGNORE_CASE)
    private val LINK_CLOSE = Regex("^</a>", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("^&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|lt|gt|amp|quot);")

    fun escape(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (c in s) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Cuts on a code-point boundary and appends `…`; the result is at most [max] long. */
    fun trim(s: String, max: Int): String {
        if (s.length <= max) return s
        if (max <= 0) return ""
        var cut = max - 1
        if (cut > 0 && Character.isHighSurrogate(s[cut - 1])) cut--
        return s.substring(0, cut) + "…"
    }

    // ---- sanitizeHtml ----

    private class Open(val name: String, val tag: String)

    fun sanitizeHtml(s: String): String {
        val out = StringBuilder(s.length + 16)
        val stack = ArrayList<Open>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when (c) {
                '<' -> {
                    val rest = s.substring(i)
                    val simple = SIMPLE_TAG.find(rest)
                    val link = LINK_OPEN.find(rest)
                    val name = simple?.groupValues?.get(2)?.lowercase()
                    when {
                        simple != null && name in ALLOWED && simple.groupValues[1].isEmpty() -> {
                            val tag = "<$name>"
                            out.append(tag)
                            stack.add(Open(name!!, tag))
                            i += simple.value.length
                        }
                        simple != null && name in ALLOWED && closeTag(name!!, stack, out) -> i += simple.value.length
                        link != null -> {
                            val tag = "<a href=\"" + escapeKeepingEntities(link.groupValues[1]) + "\">"
                            out.append(tag)
                            stack.add(Open("a", tag))
                            i += link.value.length
                        }
                        LINK_CLOSE.containsMatchIn(rest) && closeTag("a", stack, out) -> i += 4
                        else -> {
                            out.append("&lt;")
                            i++
                        }
                    }
                }
                '>' -> { out.append("&gt;"); i++ }
                '&' -> {
                    val m = ENTITY.find(s.substring(i))
                    if (m != null) {
                        out.append(m.value)
                        i += m.value.length
                    } else {
                        out.append("&amp;")
                        i++
                    }
                }
                else -> { out.append(c); i++ }
            }
        }
        for (k in stack.indices.reversed()) out.append("</").append(stack[k].name).append('>')
        return out.toString()
    }

    private fun escapeKeepingEntities(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '&') {
                val m = ENTITY.find(s.substring(i))
                if (m != null) { sb.append(m.value); i += m.value.length } else { sb.append("&amp;"); i++ }
            } else { sb.append(s[i]); i++ }
        }
        return sb.toString()
    }

    /** Closes [name], re-opening any tags that were nested inside it. False if it isn't open. */
    private fun closeTag(name: String, stack: MutableList<Open>, out: StringBuilder): Boolean {
        val idx = stack.indexOfLast { it.name == name }
        if (idx < 0) return false
        val inner = stack.subList(idx + 1, stack.size).toList()
        for (k in stack.indices.reversed()) {
            if (k < idx) break
            out.append("</").append(stack[k].name).append('>')
        }
        while (stack.size > idx) stack.removeAt(stack.size - 1)
        for (o in inner) {
            out.append(o.tag)
            stack.add(o)
        }
        return true
    }

    // ---- split ----

    private class Token(val start: Int, val end: Int, val name: String, val closing: Boolean, val tag: String)

    /**
     * Splits [html] into chunks of at most [max] characters, at `\n\n`, then `\n`, then a space,
     * and only as a last resort anywhere. Never cuts inside a tag or entity; tags open at a cut
     * are closed at the end of the chunk and re-opened at the start of the next.
     */
    fun split(html: String, max: Int = 4096): List<String> {
        if (html.length <= max) return listOf(html)
        val n = html.length
        val region = IntArray(n)
        val tokens = ArrayList<Token>()
        scanStructure(html, region, tokens)

        val chunks = ArrayList<String>()
        var pos = 0
        var carried: List<Token> = emptyList() // open tags at pos
        while (pos < n) {
            val prefix = carried.joinToString("") { it.tag }
            var lim = max - prefix.length
            var cut: Int
            var next: Int
            var open: List<Token>
            while (true) {
                if (lim <= 0) lim = 1
                val b = findBreak(html, region, pos, lim)
                cut = b.first
                next = b.second
                open = openAt(carried, tokens, pos, cut)
                val total = prefix.length + (cut - pos) + open.sumOf { it.name.length + 3 }
                if (total <= max || lim <= 1) break
                lim -= (total - max)
            }
            val sb = StringBuilder(prefix).append(html, pos, cut)
            for (k in open.indices.reversed()) sb.append("</").append(open[k].name).append('>')
            if (cut > pos || prefix.isNotEmpty()) chunks.add(sb.toString())
            carried = if (next >= n) emptyList() else open
            pos = next
            if (pos >= n) break
            if (cut == n) break
        }
        return chunks
    }

    private fun scanStructure(html: String, region: IntArray, tokens: MutableList<Token>) {
        var id = 0
        var i = 0
        val n = html.length
        while (i < n) {
            if (html[i] == '<') {
                val close = html.indexOf('>', i)
                val nextOpen = html.indexOf('<', i + 1)
                if (close > 0 && (nextOpen < 0 || nextOpen > close)) {
                    id++
                    for (k in i..close) region[k] = id
                    val body = html.substring(i + 1, close)
                    val closing = body.startsWith("/")
                    val name = body.removePrefix("/").takeWhile { it.isLetterOrDigit() }.lowercase()
                    if (name.isNotEmpty()) tokens.add(Token(i, close + 1, name, closing, html.substring(i, close + 1)))
                    i = close + 1
                    continue
                }
            } else if (html[i] == '&') {
                val m = Regex("^&#?[a-zA-Z0-9]{1,10};").find(html.substring(i, minOf(n, i + 13)))
                if (m != null) {
                    id++
                    for (k in i until i + m.value.length) region[k] = id
                    i += m.value.length
                    continue
                }
            }
            i++
        }
    }

    private fun openAt(carried: List<Token>, tokens: List<Token>, from: Int, to: Int): List<Token> {
        val stack = ArrayList(carried)
        for (t in tokens) {
            if (t.start < from) continue
            if (t.end > to) break
            if (t.closing) {
                val idx = stack.indexOfLast { it.name == t.name }
                if (idx >= 0) stack.subList(idx, stack.size).clear()
            } else stack.add(t)
        }
        return stack
    }

    private fun validCut(html: String, region: IntArray, c: Int): Boolean {
        if (c <= 0 || c >= html.length) return true
        if (region[c] != 0 && region[c] == region[c - 1]) return false
        if (Character.isHighSurrogate(html[c - 1]) && Character.isLowSurrogate(html[c])) return false
        return true
    }

    /** Returns (cut, nextPos): the chunk is html[pos, cut) and the next one starts at nextPos. */
    private fun findBreak(html: String, region: IntArray, pos: Int, lim: Int): Pair<Int, Int> {
        val n = html.length
        if (pos + lim >= n) return n to n
        val limit = pos + lim
        for (sep in listOf("\n\n", "\n", " ")) {
            var i = html.lastIndexOf(sep, limit)
            while (i > pos) {
                if (region[i] == 0) return i to (i + sep.length)
                i = html.lastIndexOf(sep, i - 1)
            }
        }
        var c = limit
        while (c > pos && !validCut(html, region, c)) c--
        if (c <= pos) {
            c = limit + 1
            while (c < n && !validCut(html, region, c)) c++
        }
        return c to c
    }
}
