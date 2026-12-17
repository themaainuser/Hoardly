package com.qualityhoarder.analysis

import com.qualityhoarder.save.CommentDoc
import com.qualityhoarder.save.SaveDocument

/**
 * Pure: the text sent to the analysing model (spec §7.5). The owner's most important rule for the
 * model is "no emojis and no em dashes", so it opens the system prompt and closes every user prompt.
 */
object AnalysisPrompt {
    const val MAX_COMMENTS = 50

    private const val RULE_EMOJI = "Do not use emojis."
    private const val RULE_DASH = "Do not use em dashes. Use commas, colons, or full stops instead."
    private const val RULE_HTML =
        "Format for Telegram HTML using only <b>, <i>, <u>, <s>, <code>, <blockquote> and <a href>. No Markdown."

    val SYSTEM: String = """
        You are a sharp short-form video strategist. The owner saves reels that catch their eye and wants to turn them into their own content. You study one saved reel at a time and tell them, plainly and concretely, what happens in it, why it works, what people react to, and how they could make their own version.

        The most important rules, which always apply:
        - $RULE_EMOJI This includes quoted comments: leave their emojis out.
        - $RULE_DASH Do not use en dashes as dashes either.

        Formatting:
        - $RULE_HTML
        - Write a literal <, > or & as &lt;, &gt; or &amp;.
        - Write plainly, with short paragraphs. Make lists from lines that start with "- ".

        Content:
        - Be specific: point to moments by time or by frame, and quote what is said or written on screen.
        - Only describe what you can see, hear or read in the material. If something is unclear, say so.
    """.trimIndent()

    private val REMINDER = "Remember: $RULE_EMOJI $RULE_DASH Use only the Telegram HTML tags allowed above."

    fun build(doc: SaveDocument, idea: String?, frameCount: Int, hasAudio: Boolean): String = buildString {
        appendLine("Analyze this reel I saved.")
        appendLine()
        appendLine("Attachments:")
        appendLine(attachments(frameCount, hasAudio))
        appendLine()
        appendLine("Data:")
        appendData(doc)
        appendLine()
        val myIdea = idea?.trim()?.takeIf { it.isNotEmpty() }
        appendLine("My idea: ${myIdea ?: "none yet"}")
        appendLine()
        appendLine("Write four sections, each starting with its heading exactly as shown:")
        appendLine()
        appendLine("<b>What happens</b>")
        appendLine("A short scene by scene description: what is shown, what is said, any on-screen text, and the music or sound.")
        appendLine()
        appendLine("<b>Why it works</b>")
        appendLine(
            "The hook in the first seconds, the structure and pacing, the editing and format techniques, " +
                "how the audio is used (voiceover, trending sound, cuts on the beat), and the mood.",
        )
        appendLine()
        appendLine("<b>What people react to</b>")
        appendLine("The themes in the comments, quoting 2 or 3 notable comments with their usernames.")
        appendLine()
        appendLine("<b>Your version</b>")
        if (myIdea != null) {
            appendLine(
                "Built around my idea: the concept, the opening hook, a scene or shot list, audio suggestions, " +
                    "a caption draft, and practical tips.",
            )
        } else {
            appendLine("I have no idea yet, so give 3 short directions I could take it.")
        }
        appendLine()
        append(REMINDER)
    }

    fun refine(previousText: String, instruction: String, doc: SaveDocument?): String = buildString {
        appendLine("Here is an analysis you wrote earlier of a reel I saved:")
        appendLine()
        appendLine("<<<")
        appendLine(stripMarker(previousText))
        appendLine(">>>")
        appendLine()
        appendLine("Revise it following my instruction: ${instruction.trim()}")
        if (doc != null) {
            appendLine()
            appendLine("For context:")
            appendLine("Caption: ${doc.caption?.takeIf { it.isNotBlank() } ?: "(none)"}")
            doc.myNote?.takeIf { it.isNotBlank() }?.let { appendLine("My note (what caught my eye): $it") }
        }
        appendLine()
        appendLine("Reply with the revised version only, following the same rules as before.")
        append(REMINDER)
    }

    private fun attachments(frameCount: Int, hasAudio: Boolean): String = when {
        frameCount > 0 && hasAudio ->
            "- $frameCount still frames from the video, in time order, spread evenly from start to end.\n" +
                "- The video's audio track, as one audio file."
        frameCount > 0 ->
            "- $frameCount still frames from the video, in time order, spread evenly from start to end.\n" +
                "- There is no audio track I could read, so judge the sound from the caption and comments only."
        hasAudio ->
            "- No frames could be read from the video.\n- The video's audio track, as one audio file."
        else ->
            "- The video could not be read, so there are no frames and no audio. Work from the data below, " +
                "and say in one line at the top that the video itself could not be read."
    }

    private fun StringBuilder.appendData(doc: SaveDocument) {
        val s = doc.source
        appendLine("Platform: ${s.platform}")
        appendLine("Link: ${s.url}")
        appendLine("Uploader: ${s.uploader?.let { "@$it" } ?: "unknown"}")
        appendLine("Duration: ${s.durationSec?.let { "$it seconds" } ?: "unknown"}")
        s.likeCount?.let { appendLine("Likes: $it") }
        s.viewCount?.let { appendLine("Views: $it") }
        appendLine("Caption: ${doc.caption?.takeIf { it.isNotBlank() } ?: "(none)"}")
        val comments = doc.comments.take(MAX_COMMENTS)
        if (comments.isEmpty()) {
            appendLine("Comments: none were collected.")
        } else {
            appendLine("Comments (${comments.size}, as @user (likes): text):")
            comments.forEach { appendLine(commentLine(it)) }
        }
        appendLine("My note (what caught my eye): ${doc.myNote?.takeIf { it.isNotBlank() } ?: "none"}")
    }

    private fun commentLine(c: CommentDoc): String {
        val user = "@" + (c.username?.takeIf { it.isNotBlank() } ?: "unknown")
        val likes = c.likeCount?.let { " ($it)" }.orEmpty()
        val text = c.text.replace(Regex("\\s*\\n\\s*"), " ").trim()
        return "$user$likes: $text"
    }

    /** The post being replied to starts with the bot's own marker; the model must not copy it. */
    private fun stripMarker(text: String): String =
        text.trim().removePrefix("🔍").removePrefix("✏️").removePrefix("✏").trim()
}
