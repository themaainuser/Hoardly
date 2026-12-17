package com.qualityhoarder.analysis

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.FakeSaveRepository
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.telegram.RecordingTelegramApi
import com.qualityhoarder.telegram.TelegramException
import com.qualityhoarder.testing.record
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Posting a paid answer survives Telegram failures: it is saved, resumed, and never overwritten. */
class AnalysisResumeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val repo = FakeSaveRepository()
    private val api = RecordingTelegramApi()
    private val model = FakeVisionModel()
    private val video = FakeVideoSource()
    private val ledger = FakeCostLedger()
    private var backups = 0
    private lateinit var store: AnalysisJobStore

    private val job = AnalysisJob.Analyze("save-1", "my idea", PLACEHOLDER)
    private val para = "word ".repeat(600).trim()                        // 2999 characters
    private val answer = listOf(para, para, para).joinToString("\n\n")   // three chunks
    private val posted = "🔍 $answer"

    private fun runner() = AnalysisJobRunner(
        repo = repo, telegram = api, channelId = CHANNEL, model = model, video = video, sampler = FakeMediaSampler(),
        ledger = ledger, results = store, scheduleBackup = { backups++ },
        workDir = { File(tmp.root, "analysis/${it.saveId}-${it.placeholderMessageId}") }, clock = { NOW },
    )

    private fun partialFailure(reason: String) =
        "⚠️ Couldn't post the rest of the analysis: $reason. Reply here with your idea to try again."

    @Before fun setUp() {
        store = AnalysisJobStore(tmp.newFolder("jobs"))
        repo.saves.value = listOf(record())
        model.result = ModelResult(answer, 1.0)
    }

    @Test fun aRetryContinuesFromTheNextUnpostedChunk() = runTest {
        var sends = 0
        api.onSend = { _, _ -> if (++sends == 2) throw IOException("Telegram request failed (SocketException)") }
        assertEquals(JobOutcome.RETRY, runner().run(job, 0))
        assertEquals(1, api.edits.size)
        val chunk2 = api.sent.single()
        assertEquals(SavedResult(posted, chunksPosted = 2, lastMessageId = chunk2.messageId), store.readResult(PLACEHOLDER))

        assertEquals(JobOutcome.DONE, runner().run(job, 1))
        assertEquals("the placeholder is not edited again", 1, api.edits.size)
        assertEquals(2, api.sent.size)
        val chunk3 = api.sent[1]
        assertEquals(chunk2.messageId, chunk3.replyTo)
        assertEquals(1, model.analyzeCalls.size)
        assertEquals(1, video.calls.size)
        assertEquals(listOf(1_000_000L), ledger.added)
        for (id in listOf(PLACEHOLDER, chunk2.messageId, chunk3.messageId)) {
            assertEquals(LinkKind.ANALYSIS, repo.links[id]!!.kind)
        }
        assertNull(store.readResult(PLACEHOLDER))
        assertEquals(1, backups)
    }

    @Test fun aPermanentFailureAfterChunkOneRepliesInsteadOfOverwritingIt() = runTest {
        api.onSend = { _, html -> if (html) throw TelegramException(400, "Bad Request: not enough rights", null) }
        assertEquals(JobOutcome.DONE, runner().run(job, 0))

        val edit = api.edits.single()
        assertEquals(PLACEHOLDER, edit.messageId)
        assertTrue("chunk 1 stays in the placeholder", edit.text.startsWith("🔍 word"))
        val reply = api.sent.single()
        assertEquals(partialFailure("Telegram refused the post"), reply.text)
        assertFalse(reply.html)
        assertEquals(PLACEHOLDER, reply.replyTo)
        assertEquals(BotMessageLink(reply.messageId, "save-1", LinkKind.PROMPT, null, NOW, answered = false), repo.links[reply.messageId])
        assertEquals(LinkKind.ANALYSIS, repo.links[PLACEHOLDER]!!.kind)
        assertNull(store.readResult(PLACEHOLDER))
        assertEquals(listOf(1_000_000L), ledger.added)
    }

    @Test fun retriesRunningOutAfterChunkOneAlsoReplyInsteadOfOverwriting() = runTest {
        api.onSend = { _, html -> if (html) throw IOException("Telegram request failed (UnknownHostException)") }
        assertEquals(JobOutcome.RETRY, runner().run(job, 0))
        assertEquals(JobOutcome.RETRY, runner().run(job, 1))
        assertEquals(JobOutcome.DONE, runner().run(job, 2))

        assertEquals(1, api.edits.size)
        assertTrue(api.edits.single().text.startsWith("🔍 word"))
        assertEquals(partialFailure("Network problem"), api.sent.single().text)
        assertEquals(1, model.analyzeCalls.size)
        assertNull(store.readResult(PLACEHOLDER))
    }

    @Test fun aResultSavedByAnEarlierRunIsPostedWithoutTheModel() = runTest {
        store.writeResult(PLACEHOLDER, SavedResult("🔍 saved answer"))
        assertEquals(JobOutcome.DONE, runner().run(job, 0))
        assertTrue(model.analyzeCalls.isEmpty())
        assertTrue(video.calls.isEmpty())
        assertTrue(ledger.added.isEmpty())
        assertEquals("🔍 saved answer", api.edits.single().text)
        assertNull(store.readResult(PLACEHOLDER))
    }

    @Test fun aRevisionIsSavedAndResumedToo() = runTest {
        val refine = AnalysisJob.Refine("save-1", "🔍 old", "shorter", PLACEHOLDER)
        model.result = ModelResult("shorter now", 0.05)
        var failEdits = true
        api.onEdit = { _, _ -> if (failEdits) throw TelegramException(502, "Bad Gateway", null) }
        assertEquals(JobOutcome.RETRY, runner().run(refine, 0))
        failEdits = false
        assertEquals(JobOutcome.DONE, runner().run(refine, 1))
        assertEquals(1, model.refineCalls.size)
        assertEquals("✏️ shorter now", api.edits.single().text)
        assertEquals(listOf(50_000L), ledger.added)
    }

    private companion object {
        const val CHANNEL = -100123L
        const val PLACEHOLDER = 500L
        const val NOW = 1_797_500_000_000L
    }
}
