package com.qualityhoarder.save

import com.qualityhoarder.telegram.TgText

/** Builds the plain-text channel caption (no parse_mode, so no escaping). */
object CaptionFormatter {
    fun build(note: String?, uploader: String?, caption: String?, url: String, max: Int = 1024): String {
        var noteLine = note?.takeIf { it.isNotBlank() }?.let { "💡 $it" }
        val uploaderLine = uploader?.takeIf { it.isNotBlank() }?.let { "👤 @$it" }
        val captionText = caption?.takeIf { it.isNotBlank() }
        val urlLine = url.takeIf { it.isNotBlank() }?.let { "🔗 $it" }

        fun fixed() = listOfNotNull(noteLine, uploaderLine, urlLine)
        // +1 per newline joining the 📝 line (if present) to the others.
        fun fixedLength(): Int = fixed().sumOf { it.length } + maxOf(fixed().size - 1, 0)

        if (fixedLength() > max) {
            // Last resort: trim the note line so the rest fits.
            val others = listOfNotNull(uploaderLine, urlLine)
            val othersLen = others.sumOf { it.length } + others.size  // each followed by a newline
            if (noteLine != null) noteLine = TgText.trim(noteLine, maxOf(max - othersLen, 0))
        }

        var captionLine: String? = null
        if (captionText != null) {
            val used = fixed().filter { it.isNotEmpty() }.let { l -> l.sumOf { it.length } + l.size }
            val room = max - used
            if (room > 3) captionLine = TgText.trim("📝 $captionText", room)
        }
        val lines = listOfNotNull(noteLine?.takeIf { it.isNotEmpty() }, uploaderLine, captionLine, urlLine)
        return TgText.trim(lines.joinToString("\n"), max)
    }
}
