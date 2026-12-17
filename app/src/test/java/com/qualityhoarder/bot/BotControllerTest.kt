package com.qualityhoarder.bot

import com.qualityhoarder.analysis.AnalysisJob
import com.qualityhoarder.analysis.FakeAnalysisLauncher
import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.FakeSaveRepository
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.data.SaveStatus
import com.qualityhoarder.save.SaveDocumentJson
import com.qualityhoarder.save.toDocument
import com.qualityhoarder.telegram.InlineButton
import com.qualityhoarder.telegram.RecordingTelegramApi
import com.qualityhoarder.telegram.TgChat
import com.qualityhoarder.telegram.TgDocument
import com.qualityhoarder.telegram.TgMessage
import com.qualityhoarder.telegram.TgVideo
import com.qualityhoarder.testing.record
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BotControllerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val repo = FakeSaveRepository()
    private val api = RecordingTelegramApi()
    private val launcher = FakeAnalysisLauncher()
    private val logged = mutableListOf<String>()
    private var hasKey = true
    /** What a restore from the pinned backup does; it is logged as an event. */
    private var restoreAction: suspend () -> Unit = {}

    private val controller by lazy {
        BotController(
            api = api, repo = repo, channelId = { CHANNEL }, hasKey = { hasKey },
            restore = { api.events += "restore"; restoreAction() },
            launcher = launcher, tmpDir = tmp.root, clock = { NOW }, log = { logged += it },
        )
    }

    private val chat = TgChat(CHANNEL, "channel")
    private val jsonPost = TgMessage(10L, chat, 1L, document = TgDocument("json-file", "C9xYz.json"))
    private val tapped = TgMessage(11L, chat, 1L, caption = "@someone", video = TgVideo("video-file"), replyToMessage = jsonPost)

    private val prompt = "💭 How should I analyze this video? Reply to this post with your own idea, or pick one below. The video, caption and comments are always included."
    private val noteRow = listOf(InlineButton("Video + my note", "idea:save-1:note"))
    private val noneRow = listOf(InlineButton("Video only, suggest ideas", "idea:save-1:none"))

    @Before fun setUp() {
        repo.saves.value = listOf(record())
    }

    private fun promptLink(id: Long = 50L, createdAt: Long = NOW - 60_000, answered: Boolean = false) =
        BotMessageLink(id, "save-1", LinkKind.PROMPT, null, createdAt, answered)

    // ---- AnalyzeTapped ----

    @Test fun aTapWithNoKeyIsAnsweredAndNothingIsPosted() = runTest {
        hasKey = false
        controller.handle(BotAction.AnalyzeTapped("cb-1", "save-1", tapped))
        assertEquals(listOf("cb-1" to "Add your OpenRouter key in QualityHoarder first"), api.answers)
        assertTrue(api.sent.isEmpty())
        assertTrue(repo.links.isEmpty())
    }

    @Test fun aSecondTapWhileAPromptWaitsIsAnsweredAndNothingIsPosted() = runTest {
        repo.links[50L] = promptLink()
        controller.handle(BotAction.AnalyzeTapped("cb-1", "save-1", tapped))
        assertEquals(listOf("cb-1" to "Already waiting for your idea above."), api.answers)
        assertTrue(api.sent.isEmpty())
    }

    @Test fun aPromptOlderThanAnHourDoesNotBlockANewOne() = runTest {
        repo.links[50L] = promptLink(createdAt = NOW - 61 * 60_000L)
        controller.handle(BotAction.AnalyzeTapped("cb-1", "save-1", tapped))
        assertEquals(prompt, api.sent.single().text)
    }

    @Test fun aTapPostsTheIdeaPromptUnderTheVideoAndRecordsIt() = runTest {
        controller.handle(BotAction.AnalyzeTapped("cb-1", "save-1", tapped))
        assertEquals(listOf("cb-1" to null), api.answers)
        val sent = api.sent.single()
        assertEquals(RecordingTelegramApi.Sent(CHANNEL, prompt, false, 11L, listOf(noteRow, noneRow), 900L), sent)
        assertEquals(BotMessageLink(900L, "save-1", LinkKind.PROMPT, null, NOW, answered = false), repo.links[900L])
        assertEquals(listOf("answer:cb-1", "send:$prompt"), api.events)
        assertTrue(launcher.launched.isEmpty())
    }

    @Test fun withoutANoteOnlyJustAnalyzeIsOffered() = runTest {
        for (note in listOf(null, "   ")) {
            api.sent.clear()
            repo.links.clear()
            repo.saves.value = listOf(record(note = note))
            controller.handle(BotAction.AnalyzeTapped("cb-1", "save-1", tapped))
            assertEquals(listOf(noneRow), api.sent.single().keyboard)
        }
    }

    @Test fun anUnknownSaveIsRestoredFromTheBackupFirst() = runTest {
        repo.saves.value = emptyList()
        restoreAction = { repo.mergeAll(listOf(record(videoMessageId = 77L)), emptyList()) }
        controller.handle(BotAction.AnalyzeTapped("cb-1", "save-1", tapped))
        assertEquals(listOf("answer:cb-1", "restore", "send:$prompt"), api.events)
        assertEquals(77L, api.sent.single().replyTo)
        assertTrue(api.downloads.isEmpty())
    }

    @Test fun whenTheBackupLacksItTheSaveIsRebuiltFromTheTappedPost() = runTest {
        repo.saves.value = emptyList()
        val original = record(id = "save-9", note = "loved the zoom", caption = "a caption", uploader = "maker")
        api.files["json-file"] = SaveDocumentJson.encode(original.toDocument()).toByteArray()

        controller.handle(BotAction.AnalyzeTapped("cb-1", "save-9", tapped))

        assertEquals(listOf("answer:cb-1", "restore", "download:json-file", "send:$prompt"), api.events)
        val rebuilt = repo.get("save-9")!!
        assertEquals(original.url, rebuilt.url)
        assertEquals(original.platform, rebuilt.platform)
        assertEquals(original.shortcode, rebuilt.shortcode)
        assertEquals("loved the zoom", rebuilt.note)
        assertEquals("a caption", rebuilt.caption)
        assertEquals("maker", rebuilt.uploader)
        assertEquals(original.toDocument().comments, rebuilt.toDocument().comments)
        assertEquals(original.durationSec, rebuilt.durationSec)
        assertEquals(original.savedAt, rebuilt.savedAt)
        assertEquals(11L, rebuilt.videoMessageId)
        assertEquals("video-file", rebuilt.videoFileId)
        assertEquals(10L, rebuilt.jsonMessageId)
        assertEquals("json-file", rebuilt.jsonFileId)
        assertEquals(SaveStatus.IN_CHANNEL, rebuilt.status)
        assertEquals(11L, api.sent.single().replyTo)
        assertEquals("idea:save-9:note", api.sent.single().keyboard!!.first().single().callbackData)
        assertTrue("the downloaded JSON is deleted", tmp.root.walk().none { it.isFile })
    }

    @Test fun aFailedRestoreStillFallsBackToTheTappedPost() = runTest {
        repo.saves.value = emptyList()
        restoreAction = { throw IOException("Telegram request failed (UnknownHostException)") }
        api.files["json-file"] = SaveDocumentJson.encode(record().toDocument()).toByteArray()
        controller.handle(BotAction.AnalyzeTapped("cb-1", "save-1", tapped))
        assertEquals(prompt, api.sent.single().text)
        assertTrue(repo.get("save-1") != null)
    }

    @Test fun whenNothingWorksTheBotSaysItLostTrack() = runTest {
        repo.saves.value = emptyList()
        val lost = "I lost track of this one. Tap 🔍 Analyze again."
        val bare = tapped.copy(replyToMessage = null)
        controller.handle(BotAction.AnalyzeTapped("cb-1", "save-1", bare))
        assertEquals(RecordingTelegramApi.Sent(CHANNEL, lost, false, 11L, null, 900L), api.sent.single())
        assertEquals(LinkKind.OTHER, repo.links[900L]!!.kind)

        api.sent.clear()
        api.files["json-file"] = "not json".toByteArray()          // the document can't be read either
        controller.handle(BotAction.AnalyzeTapped("cb-2", "save-1", tapped))
        assertEquals(lost, api.sent.single().text)
        assertNull(repo.get("save-1"))
    }

    // ---- IdeaChosen ----

    @Test fun useMyNoteStartsAnAnalysisWithTheNote() = runTest {
        repo.links[50L] = promptLink()
        controller.handle(BotAction.IdeaChosen("cb-2", "save-1", useNote = true, promptMessageId = 50L))
        assertEquals(listOf("cb-2" to null), api.answers)
        assertTrue(repo.links[50L]!!.answered)
        assertEquals(RecordingTelegramApi.Sent(CHANNEL, "⏳ Analyzing…", false, 50L, null, 900L), api.sent.single())
        assertEquals(BotMessageLink(900L, "save-1", LinkKind.ANALYSIS, null, NOW), repo.links[900L])
        assertEquals(listOf(AnalysisJob.Analyze("save-1", "the transition at 0:04 is so clean", 900L)), launcher.launched)
    }

    @Test fun justAnalyzeStartsAnAnalysisWithNoIdea() = runTest {
        repo.links[50L] = promptLink()
        controller.handle(BotAction.IdeaChosen("cb-2", "save-1", useNote = false, promptMessageId = 50L))
        assertEquals(listOf(AnalysisJob.Analyze("save-1", null, 900L)), launcher.launched)
    }

    @Test fun aChoiceOnAnAnsweredPromptOnlyStopsTheSpinner() = runTest {
        repo.links[50L] = promptLink(answered = true)
        controller.handle(BotAction.IdeaChosen("cb-2", "save-1", useNote = true, promptMessageId = 50L))
        assertEquals(listOf("cb-2" to null), api.answers)
        assertTrue(api.sent.isEmpty())
        assertTrue(launcher.launched.isEmpty())
    }

    @Test fun aDoubleTapStartsOneAnalysis() = runTest {
        repo.links[50L] = promptLink()
        repeat(2) { controller.handle(BotAction.IdeaChosen("cb-$it", "save-1", useNote = false, promptMessageId = 50L)) }
        assertEquals(1, launcher.launched.size)
        assertEquals(1, api.sent.size)
    }

    @Test fun aChoiceWithNoKeyExplainsWhereToAddIt() = runTest {
        repo.links[50L] = promptLink()
        hasKey = false
        controller.handle(BotAction.IdeaChosen("cb-2", "save-1", useNote = false, promptMessageId = 50L))
        val sent = api.sent.single()
        assertEquals("Add your OpenRouter key in QualityHoarder (Settings) to use Analyze.", sent.text)
        assertFalse(sent.html)
        assertEquals(50L, sent.replyTo)
        assertTrue(launcher.launched.isEmpty())
    }

    // ---- IdeaReplied / RefineReplied / LostTrack ----

    @Test fun aRepliedIdeaStartsAnAnalysisUnderTheReply() = runTest {
        repo.links[50L] = promptLink()
        controller.handle(BotAction.IdeaReplied("save-1", promptMessageId = 50L, replyMessageId = 60L, idea = "with my dog"))
        assertTrue(repo.links[50L]!!.answered)
        assertEquals(RecordingTelegramApi.Sent(CHANNEL, "⏳ Analyzing…", false, 60L, null, 900L), api.sent.single())
        assertEquals(LinkKind.ANALYSIS, repo.links[900L]!!.kind)
        assertEquals(listOf(AnalysisJob.Analyze("save-1", "with my dog", 900L)), launcher.launched)
        assertTrue(api.answers.isEmpty())
    }

    @Test fun aReplyToAnAnalysisStartsARevision() = runTest {
        controller.handle(BotAction.RefineReplied(null, 70L, 71L, "make it 3 scenes", null, "🔍 the old analysis"))
        assertEquals(RecordingTelegramApi.Sent(CHANNEL, "⏳ Revising…", false, 71L, null, 900L), api.sent.single())
        assertEquals(BotMessageLink(900L, null, LinkKind.ANALYSIS, null, NOW), repo.links[900L])
        assertEquals(listOf(AnalysisJob.Refine(null, "🔍 the old analysis", "make it 3 scenes", 900L)), launcher.launched)
    }

    @Test fun aRevisionWithNoKeyExplainsWhereToAddIt() = runTest {
        hasKey = false
        controller.handle(BotAction.RefineReplied("save-1", 70L, 71L, "shorter", null, "🔍 old"))
        assertEquals("Add your OpenRouter key in QualityHoarder (Settings) to use Analyze.", api.sent.single().text)
        assertTrue(launcher.launched.isEmpty())
    }

    @Test fun lostTrackRepliesOnce() = runTest {
        controller.handle(BotAction.LostTrack(80L))
        assertEquals(
            RecordingTelegramApi.Sent(CHANNEL, "I lost track of this one. Tap 🔍 Analyze again.", false, 80L, null, 900L),
            api.sent.single(),
        )
    }

    @Test fun otherActionsDoNothing() = runTest {
        listOf(
            BotAction.ChannelLinked(-100L, "Vault", 1L),
            BotAction.IgnoredCallback("cb-3"),
            BotAction.Ignore("other chat"),
        ).forEach { controller.handle(it) }
        assertTrue(api.events.isEmpty())
        assertTrue(repo.links.isEmpty())
    }

    // ---- failures ----

    @Test fun aFailureIsSwallowedAndOnlyItsClassNameIsLogged() = runTest {
        api.onSend = { _, _ -> throw IOException("https://api.telegram.org/bot123:SECRET/sendMessage") }
        controller.handle(BotAction.LostTrack(80L))
        assertEquals(1, logged.size)
        assertTrue(logged.single(), logged.single().contains("IOException"))
        assertFalse(logged.single(), logged.single().contains("SECRET"))
    }

    @Test fun anExpiredTapStillGetsItsPrompt() = runTest {
        api.onAnswer = { throw IOException("query is too old") }
        controller.handle(BotAction.AnalyzeTapped("cb-1", "save-1", tapped))
        assertEquals(prompt, api.sent.single().text)
    }

    @Test fun cancellationIsNotSwallowed() = runTest {
        api.onSend = { _, _ -> throw CancellationException("stop") }
        try {
            controller.handle(BotAction.LostTrack(80L))
            fail("expected the cancellation to propagate")
        } catch (e: CancellationException) {
            assertEquals("stop", e.message)
        }
    }

    private companion object {
        const val CHANNEL = -100123L
        const val NOW = 1_797_500_000_000L
    }
}
