package com.qualityhoarder.analysis

/**
 * Pure: a safety net behind the prompt's "no em dashes" rule. An em dash (or a spaced en dash used
 * as one) becomes a comma, and an em dash used as a bullet becomes "- ". Emojis are left alone:
 * the prompt rules them out, and a quoted comment may still carry one.
 */
object StyleGuard {
    /** An optional comma, then an em dash (or a spaced en dash) with the spaces around it. */
    private val DASH = Regex(",?[ \\t]*(?:—+|(?<=[ \\t])–(?=[ \\t]))[ \\t]*")

    fun clean(text: String): String = DASH.replace(text) { m ->
        val start = m.range.first
        val end = m.range.last + 1
        val lineStart = text.lastIndexOf('\n', start - 1) + 1
        val atLineStart = text.substring(lineStart, start).isBlank() && !m.value.startsWith(",")
        val atLineEnd = end >= text.length || text[end] == '\n' || text[end] == '\r'
        when {
            atLineStart && !atLineEnd -> "- "
            atLineEnd -> ","
            else -> ", "
        }
    }
}
