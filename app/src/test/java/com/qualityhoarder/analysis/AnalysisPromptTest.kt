package com.qualityhoarder.analysis

import com.qualityhoarder.save.CommentDoc
import com.qualityhoarder.save.SaveDocumentJson
import com.qualityhoarder.save.toDocument
import com.qualityhoarder.testing.record
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisPromptTest {
    private val doc = record(durationSec = 27).toDocument(ZoneOffset.UTC)

    private val headings = listOf(
        "<b>What happens</b>", "<b>Why it works</b>", "<b>What people react to</b>", "<b>Your version</b>",
    )

    private fun assertStyleRules(text: String) {
        assertTrue(text, text.contains("Do not use emojis."))
        assertTrue(text, text.contains("Do not use em dashes. Use commas, colons, or full stops instead."))
    }

    @Test fun systemCarriesTheExactRules() {
        val s = AnalysisPrompt.SYSTEM
        assertStyleRules(s)
        assertTrue(
            s.contains(
                "Format for Telegram HTML using only <b>, <i>, <u>, <s>, <code>, <blockquote> and <a href>. No Markdown.",
            ),
        )
        assertTrue(s.contains("\"- \""))
        assertTrue(s.contains("strategist"))
    }

    @Test fun thePromptsThemselvesUseNoEmDash() {
        assertFalse(AnalysisPrompt.SYSTEM.contains('—'))
        assertFalse(AnalysisPrompt.build(doc, "an idea", 12, true).contains('—'))
        assertFalse(AnalysisPrompt.refine("old", "shorter", doc).contains('—'))
    }

    @Test fun buildGivesTheDataTheFourHeadingsAndTheStyleRules() {
        val p = AnalysisPrompt.build(doc, "do it with my cat", 12, hasAudio = true)
        assertTrue(p.contains("someone"))
        assertTrue(p.contains("full original caption"))
        assertTrue(p.contains("27 seconds"))
        assertTrue(p, p.contains("@a_user (210): the cut at 0:04 😮"))
        assertTrue(p.contains("the transition at 0:04 is so clean"))
        assertTrue(p.contains("do it with my cat"))
        headings.forEach { assertTrue(it, p.contains(it)) }
        assertTrue(p.contains("music or sound"))
        assertStyleRules(p)
        assertFalse(p.contains("3 short directions"))
    }

    @Test fun buildExplainsTheAttachments() {
        val full = AnalysisPrompt.build(doc, null, 12, hasAudio = true)
        assertTrue(full.contains("12 still frames"))
        assertTrue(full.contains("in time order"))
        assertTrue(full.contains("audio track"))

        val silent = AnalysisPrompt.build(doc, null, 9, hasAudio = false)
        assertTrue(silent.contains("9 still frames"))
        assertTrue(silent, silent.contains("no audio track"))

        val unread = AnalysisPrompt.build(doc, null, 0, hasAudio = false)
        assertFalse(unread.contains("still frames"))
        assertTrue(unread, unread.contains("The video could not be read"))
    }

    @Test fun withNoIdeaItAsksForThreeShortDirections() {
        val p = AnalysisPrompt.build(doc, null, 12, true)
        assertTrue(p.contains("3 short directions"))
        assertTrue(AnalysisPrompt.build(doc, "   ", 12, true).contains("3 short directions"))
    }

    @Test fun commentsAreCappedAtFifty() {
        val many = (0 until 60).map { CommentDoc("u$it", "c$it", it.toLong(), null) }
        val big = record(commentsJson = SaveDocumentJson.encodeComments(many)).toDocument(ZoneOffset.UTC)
        val p = AnalysisPrompt.build(big, null, 12, true)
        assertTrue(p.contains("@u49 (49): c49"))
        assertFalse(p.contains("@u50 "))
        assertEquals(50, Regex("^@u\\d+ ", RegexOption.MULTILINE).findAll(p).count())
    }

    @Test fun aCommentWithoutUsernameOrLikesStillReadsWell() {
        val odd = listOf(CommentDoc(null, "line one\nline two", null, null))
        val d = record(commentsJson = SaveDocumentJson.encodeComments(odd)).toDocument(ZoneOffset.UTC)
        val p = AnalysisPrompt.build(d, null, 12, true)
        assertTrue(p, p.contains("@unknown: line one line two"))
    }

    @Test fun refineHasThePreviousTextTheInstructionAndTheContext() {
        val p = AnalysisPrompt.refine("🔍 What happens\nA cat jumps.", "make it 3 scenes", doc)
        assertTrue(p.contains("What happens\nA cat jumps."))
        assertFalse(p.contains("🔍"))
        assertTrue(p.contains("make it 3 scenes"))
        assertTrue(p.contains("full original caption"))
        assertTrue(p.contains("the transition at 0:04 is so clean"))
        assertTrue(p.contains("revised version only"))
        assertStyleRules(p)
    }

    @Test fun refineWorksWithoutTheSave() {
        val p = AnalysisPrompt.refine("✏️ Old text", "shorter", null)
        assertTrue(p.contains("Old text"))
        assertFalse(p.contains("✏"))
        assertTrue(p.contains("shorter"))
        assertFalse(p.contains("Caption"))
    }
}
