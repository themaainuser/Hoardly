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

class AnalysisJobRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val repo = FakeSaveRepository()
    private val api = RecordingTelegramApi()
    private val model = FakeVisionModel()
    private val video = FakeVideoSource()
    private val sampler = FakeMediaSampler()
    private val ledger = FakeCostLedger()
    private val logged = mutableListOf<String>()
    private var backups = 0
    private lateinit var work: File
    private lateinit var store: AnalysisJobStore

    private val analyze = AnalysisJob.Analyze("save-1", "my idea", PLACEHOLDER)
    private val refine = AnalysisJob.Refine("save-1", "🔍 What happens\nA cat jumps.", "make it shorter", PLACEHOLDER)

    private fun runner() = AnalysisJobRunner(
        repo = repo, telegram = api, channelId = CHANNEL, model = model, video = video, sampler = sampler,
        ledger = ledger, results = store, scheduleBackup = { backups++ }, workDir = { File(work, "${it.saveId}-${it.placeholderMessageId}") },
        clock = { NOW }, log = { logged += it },
    )

    private fun videoDir() = File(work, "save-1-$PLACEHOLDER")
    private fun failureText(reason: String) = "⚠️ Analysis failed: $reason. Reply here with your idea to try again."
    private fun analysisLink(id: Long, saveId: String? = "save-1") = BotMessageLink(id, saveId, LinkKind.ANALYSIS, null, NOW)
    private fun promptLink(saveId: String? = "save-1") =
        BotMessageLink(PLACEHOLDER, saveId, LinkKind.PROMPT, null, NOW, answered = false)

    @Before fun setUp() {
        work = tmp.newFolder("analysis")
        store = AnalysisJobStore(tmp.newFolder("jobs"))
        repo.saves.value = listOf(record())
        repo.links[PLACEHOLDER] = BotMessageLink(PLACEHOLDER, "save-1", LinkKind.ANALYSIS, null, NOW - 1000)
    }

    @Test fun aSuccessfulAnalysisReplacesThePlaceholderAndRecordsEverything() = runTest {
        assertEquals(JobOutcome.DONE, runner().run(analyze, attempt = 0))

        assertEquals(
            listOf(RecordingTelegramApi.Edit(CHANNEL, PLACEHOLDER, "🔍 <b>What happens</b>\nA cat.", html = true)),
            api.edits,
        )
        assertTrue(api.sent.isEmpty())
        assertEquals(analysisLink(PLACEHOLDER), repo.links[PLACEHOLDER])
        assertEquals(listOf(420_000L), ledger.added)
        assertEquals(1, backups)

        val call = model.analyzeCalls.single()
        assertEquals(12, call.frames.size)
        assertTrue(call.wav != null)
        assertTrue(call.prompt.contains("12 still frames"))
        assertTrue(call.prompt.contains("my idea"))
        assertTrue(call.prompt.contains("full original caption"))
        assertEquals(listOf("save-1" to videoDir()), video.calls)
    }

    @Test fun theVideoIsDeletedRightAfterSamplingBeforeTheModelIsCalled() = runTest {
        var dirExistedAtModelCall: Boolean? = null
        model.onCall = { dirExistedAtModelCall = videoDir().exists() }
        runner().run(analyze, 0)
        assertEquals(listOf(true), sampler.existed)
        assertEquals(false, dirExistedAtModelCall)
        assertFalse(videoDir().exists())
    }

    @Test fun theVideoIsDeletedEvenWhenSamplingFails() = runTest {
        sampler.error = IllegalStateException("decoder broke")
        assertEquals(JobOutcome.DONE, runner().run(analyze, 0))
        assertFalse(videoDir().exists())
        val call = model.analyzeCalls.single()
        assertTrue(call.frames.isEmpty())
        assertNull(call.wav)
    }

    @Test fun noVideoMeansATextOnlyAnalysisThatSaysSo() = runTest {
        video.missing = true
        assertEquals(JobOutcome.DONE, runner().run(analyze, 0))
        assertTrue(sampler.calls.isEmpty())
        val call = model.analyzeCalls.single()
        assertTrue(call.frames.isEmpty())
        assertNull(call.wav)
        assertTrue(call.prompt.contains("The video could not be read"))
        assertEquals("🔍 <b>What happens</b>\nA cat.", api.edits.single().text)
    }

    @Test fun aVideoSourceErrorAlsoMeansTextOnly() = runTest {
        video.error = IOException("boom")
        assertEquals(JobOutcome.DONE, runner().run(analyze, 0))
        assertTrue(model.analyzeCalls.single().frames.isEmpty())
    }

    @Test fun framesWithoutAudioAreSaidToHaveNoAudio() = runTest {
        sampler.sample = MediaSample(List(5) { byteArrayOf(1) }, null)
        runner().run(analyze, 0)
        val prompt = model.analyzeCalls.single().prompt
        assertTrue(prompt.contains("5 still frames"))
        assertTrue(prompt.contains("no audio track"))
    }

    @Test fun theTextIsCleanedOfEmDashesAndUnsafeHtml() = runTest {
        model.result = ModelResult("Fast — then slow <script>x</script> & done", null)
        runner().run(analyze, 0)
        assertEquals("🔍 Fast, then slow &lt;script&gt;x&lt;/script&gt; &amp; done", api.edits.single().text)
        assertEquals(listOf(0L), ledger.added)
    }

    @Test fun aLongResultIsSplitIntoReplyChainedChunks() = runTest {
        val para = "word ".repeat(600).trim()                       // 2999 characters
        model.result = ModelResult(listOf(para, para, para).joinToString("\n\n"), 1.0)
        runner().run(analyze, 0)

        val edit = api.edits.single()
        assertEquals(PLACEHOLDER, edit.messageId)
        assertTrue(edit.text.startsWith("🔍 word"))
        assertEquals(2, api.sent.size)
        assertEquals(PLACEHOLDER, api.sent[0].replyTo)
        assertEquals(api.sent[0].messageId, api.sent[1].replyTo)
        (listOf(edit.text) + api.sent.map { it.text }).forEach { assertTrue(it.length <= 4096) }
        assertTrue(api.sent.all { it.html })
        assertEquals(analysisLink(PLACEHOLDER), repo.links[PLACEHOLDER])
        api.sent.forEach { assertEquals(analysisLink(it.messageId), repo.links[it.messageId]) }
    }

    @Test fun htmlTelegramCannotParseIsResentAsPlainText() = runTest {
        val parseError = TelegramException(400, "Bad Request: can't parse entities: unclosed tag", null)
        api.onEdit = { _, html -> if (html) throw parseError }
        api.onSend = { _, html -> if (html) throw parseError }
        val para = "<b>Bold</b> &amp; " + "x ".repeat(1500)
        model.result = ModelResult("$para\n\n$para\n\n$para", null)

        assertEquals(JobOutcome.DONE, runner().run(analyze, 0))
        val edit = api.edits.single()
        assertFalse(edit.html)
        assertTrue(edit.text, edit.text.startsWith("🔍 Bold & x"))
        assertTrue(api.sent.isNotEmpty())
        api.sent.forEach {
            assertFalse(it.html)
            assertFalse(it.text, it.text.contains("<b>"))
        }
        assertEquals(1, backups)
    }

    @Test fun eachModelErrorBecomesItsCuratedTextAndAPromptLink() = runTest {
        val cases = listOf(
            ModelErrorKind.KEY_REJECTED to "OpenRouter rejected the key",
            ModelErrorKind.NO_CREDITS to "Out of OpenRouter credits",
            ModelErrorKind.EMPTY to "No answer from the model",
            ModelErrorKind.REFUSED to "OpenRouter refused the request",
            ModelErrorKind.BUSY to "OpenRouter is busy",
            ModelErrorKind.NETWORK to "Network problem",
        )
        for ((kind, reason) in cases) {
            api.edits.clear()
            model.error = ModelException(kind)
            assertEquals(kind.name, JobOutcome.DONE, runner().run(analyze, attempt = 2))
            assertEquals(
                listOf(RecordingTelegramApi.Edit(CHANNEL, PLACEHOLDER, failureText(reason), html = false)),
                api.edits,
            )
            assertEquals(promptLink(), repo.links[PLACEHOLDER])
        }
        assertTrue(ledger.added.isEmpty())
        assertEquals(0, backups)
    }

    @Test fun busyOrNetworkOnAnEarlyAttemptRetriesAndLeavesThePlaceholder() = runTest {
        for (kind in listOf(ModelErrorKind.BUSY, ModelErrorKind.NETWORK)) {
            model.error = ModelException(kind)
            assertEquals(JobOutcome.RETRY, runner().run(analyze, attempt = 0))
            assertEquals(JobOutcome.RETRY, runner().run(analyze, attempt = 1))
        }
        assertTrue(api.edits.isEmpty())
        assertEquals(LinkKind.ANALYSIS, repo.links[PLACEHOLDER]!!.kind)
        assertFalse(videoDir().exists())
    }

    @Test fun aRejectedKeyIsNeverRetried() = runTest {
        model.error = ModelException(ModelErrorKind.KEY_REJECTED)
        assertEquals(JobOutcome.DONE, runner().run(analyze, attempt = 0))
        assertEquals(failureText("OpenRouter rejected the key"), api.edits.single().text)
    }

    @Test fun aMissingSaveFails() = runTest {
        val job = AnalysisJob.Analyze("gone", null, PLACEHOLDER)
        assertEquals(JobOutcome.DONE, runner().run(job, 0))
        assertTrue(model.analyzeCalls.isEmpty())
        assertTrue(video.calls.isEmpty())
        assertEquals(failureText("Save not found"), api.edits.single().text)
        assertEquals(promptLink(saveId = "gone"), repo.links[PLACEHOLDER])
    }

    @Test fun refineIsTextOnlyAndUsesThePreviousTextAndTheInstruction() = runTest {
        model.result = ModelResult("<b>What happens</b>\nShorter.", 0.05)
        assertEquals(JobOutcome.DONE, runner().run(refine, 0))

        assertTrue(model.analyzeCalls.isEmpty())
        assertTrue(video.calls.isEmpty())
        val prompt = model.refineCalls.single()
        assertTrue(prompt.contains("What happens\nA cat jumps."))
        assertTrue(prompt.contains("make it shorter"))
        assertTrue(prompt.contains("full original caption"))
        assertEquals("✏️ <b>What happens</b>\nShorter.", api.edits.single().text)
        assertEquals(analysisLink(PLACEHOLDER), repo.links[PLACEHOLDER])
        assertEquals(listOf(50_000L), ledger.added)
        assertEquals(1, backups)
    }

    @Test fun refineWorksWithoutASave() = runTest {
        val job = AnalysisJob.Refine(null, "✏️ old", "shorter", PLACEHOLDER)
        assertEquals(JobOutcome.DONE, runner().run(job, 0))
        assertEquals(analysisLink(PLACEHOLDER, saveId = null), repo.links[PLACEHOLDER])
        model.error = ModelException(ModelErrorKind.NO_CREDITS)
        runner().run(job, 0)
        assertEquals(promptLink(saveId = null), repo.links[PLACEHOLDER])
    }

    @Test fun aTelegramErrorWhilePostingRetriesWithoutBuyingTheAnalysisAgain() = runTest {
        var failEdits = true
        api.onEdit = { _, _ -> if (failEdits) throw IOException("Telegram request failed (SocketTimeoutException)") }
        assertEquals(JobOutcome.RETRY, runner().run(analyze, 0))
        assertEquals(SavedResult("🔍 <b>What happens</b>\nA cat."), store.readResult(PLACEHOLDER))
        assertEquals(listOf(420_000L), ledger.added)
        assertEquals(0, backups)

        failEdits = false
        assertEquals(JobOutcome.DONE, runner().run(analyze, 1))
        assertEquals(1, model.analyzeCalls.size)
        assertEquals(1, video.calls.size)
        assertEquals(listOf(420_000L), ledger.added)
        assertEquals("🔍 <b>What happens</b>\nA cat.", api.edits.single().text)
        assertNull("the saved result is deleted once posted", store.readResult(PLACEHOLDER))
        assertEquals(1, backups)
    }

    @Test fun anAnswerCutOffAtTheLimitEndsWithAContinueLine() = runTest {
        model.result = ModelResult("<b>What happens</b>\nA cat <i>jumps", 0.1, truncated = true)
        runner().run(analyze, 0)
        assertEquals(
            "🔍 <b>What happens</b>\nA cat <i>jumps</i>\n\n(The answer was cut off. Reply \"continue\" to get the rest.)",
            api.edits.single().text,
        )
    }

    @Test fun anEmptyButBilledAnswerStillCountsItsCost() = runTest {
        model.error = ModelException(ModelErrorKind.EMPTY, costUsd = 0.3)
        assertEquals(JobOutcome.DONE, runner().run(analyze, 0))
        assertEquals(listOf(300_000L), ledger.added)
        assertEquals(failureText("No answer from the model"), api.edits.single().text)
    }

    @Test fun aTelegramRefusalWhilePostingEndsTheJob() = runTest {
        api.onEdit = { _, _ -> throw TelegramException(400, "Bad Request: message to edit not found", null) }
        assertEquals(JobOutcome.DONE, runner().run(analyze, 0))
        assertEquals(promptLink(), repo.links[PLACEHOLDER])
        assertTrue(logged.isNotEmpty())
        assertNull(store.readResult(PLACEHOLDER))
    }

    @Test fun failPostsTheGivenReason() = runTest {
        runner().fail(analyze, "No OpenRouter key in QualityHoarder")
        assertEquals(failureText("No OpenRouter key in QualityHoarder"), api.edits.single().text)
        assertEquals(promptLink(), repo.links[PLACEHOLDER])
    }

    @Test fun anUnexpectedErrorStillEndsWithAVisibleFailure() = runTest {
        model.error = IllegalStateException("weird")
        assertEquals(JobOutcome.DONE, runner().run(analyze, 0))
        assertEquals(failureText("Something went wrong"), api.edits.single().text)
        assertTrue(logged.all { !it.contains("weird") })
    }

    private companion object {
        const val CHANNEL = -100123L
        const val PLACEHOLDER = 500L
        const val NOW = 1_797_500_000_000L
    }
}
