package com.qualityhoarder.analysis

import com.qualityhoarder.data.FakeSaveRepository
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.telegram.RecordingTelegramApi
import com.qualityhoarder.telegram.TelegramException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisPosterTest {
    @Test fun plainTextDropsTagsAndDecodesEntities() {
        assertEquals(
            "Bold & <i> \"q\" é 😮 &bogus;",
            AnalysisPoster.plain("<b>Bold</b> &amp; &lt;i&gt; &quot;q&quot; &#233; &#x1F62E; &bogus;"),
        )
        assertEquals("go here", AnalysisPoster.plain("<a href=\"https://x.y/\">go here</a>"))
    }

    @Test fun anUnchangedPlaceholderCountsAsPosted() = runTest {
        val api = RecordingTelegramApi()
        api.onEdit = { _, _ -> throw TelegramException(400, "Bad Request: message is not modified", null) }
        val repo = FakeSaveRepository()
        AnalysisPoster(api, -100L, repo, clock = { 5L }).post(AnalysisJob.Analyze("s", null, 7L), SavedResult("🔍 same text")) {}
        assertEquals(LinkKind.ANALYSIS, repo.links[7L]!!.kind)
        assertTrue(api.sent.isEmpty())
    }
}
