package com.qualityhoarder.bot

import com.qualityhoarder.analysis.AnalysisJob
import com.qualityhoarder.analysis.AnalysisLauncher
import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.telegram.InlineButton
import com.qualityhoarder.telegram.TelegramApi
import com.qualityhoarder.telegram.TgMessage
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * The bot's side of the Analyze conversation (spec §7.4). It runs inline on the polling loop, so it
 * makes only quick Telegram calls and database writes; the model work is handed to [launcher].
 * Every post it makes is linked, so the listener never mistakes it for the owner's. A failure is
 * swallowed and only its class name is [log]ged; cancellation is rethrown.
 */
class BotController(
    private val api: TelegramApi,
    private val repo: SaveRepository,
    private val channelId: suspend () -> Long?,
    /** Whether an OpenRouter key is stored. Never returns the key. */
    private val hasKey: () -> Boolean,
    /** Merges the pinned backup in (`BackupManager.mergeRestore`, never `restore`). */
    private val restore: suspend () -> Unit,
    private val launcher: AnalysisLauncher,
    /** Where a tapped post's JSON is downloaded to rebuild a save; the file is deleted after. */
    private val tmpDir: File,
    private val clock: () -> Long,
    private val log: (String) -> Unit,
) : ActionHandler {

    override suspend fun handle(action: BotAction) {
        try {
            when (action) {
                is BotAction.AnalyzeTapped -> analyzeTapped(action)
                is BotAction.IdeaChosen -> ideaChosen(action)
                is BotAction.IdeaReplied -> ideaReplied(action)
                is BotAction.RefineReplied -> refineReplied(action)
                is BotAction.LostTrack -> channel()?.let { reply(it, MSG_LOST_TRACK, action.replyMessageId) }
                // Setup links the channel; the listener never changes the owner.
                is BotAction.ChannelLinked, is BotAction.IgnoredCallback, is BotAction.Ignore -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("The bot couldn't handle ${action.javaClass.simpleName} (${e.javaClass.simpleName})")
        }
    }

    private suspend fun analyzeTapped(a: BotAction.AnalyzeTapped) {
        if (!hasKey()) return answer(a.callbackId, MSG_ADD_KEY_SHORT)
        if (repo.pendingPrompt(a.saveId, clock() - PROMPT_WAIT_MS) != null) return answer(a.callbackId, MSG_ALREADY_WAITING)
        answer(a.callbackId, null)
        val channel = channel() ?: return
        val save = findSave(a.saveId, a.tapped)
            ?: return reply(channel, MSG_LOST_TRACK, a.tapped?.messageId)

        val keyboard = buildList {
            if (!save.note.isNullOrBlank()) add(listOf(InlineButton(BTN_WITH_NOTE, "idea:${save.id}:note")))
            add(listOf(InlineButton(BTN_NO_IDEA, "idea:${save.id}:none")))
        }
        val posted = api.sendMessage(channel, MSG_PROMPT, html = false, replyTo = save.videoMessageId ?: a.tapped?.messageId, keyboard = keyboard)
        repo.putLink(BotMessageLink(posted.messageId, save.id, LinkKind.PROMPT, null, clock(), answered = false))
    }

    private suspend fun ideaChosen(a: BotAction.IdeaChosen) {
        answer(a.callbackId, null)
        val link = repo.link(a.promptMessageId)
        if (link?.answered == true) return // a double tap
        markAnswered(a.promptMessageId, a.saveId, link)
        val idea = if (a.useNote) repo.get(a.saveId)?.note?.takeIf { it.isNotBlank() } else null
        startAnalysis(a.saveId, idea, replyTo = a.promptMessageId)
    }

    private suspend fun ideaReplied(a: BotAction.IdeaReplied) {
        markAnswered(a.promptMessageId, a.saveId, repo.link(a.promptMessageId))
        startAnalysis(a.saveId, a.idea, replyTo = a.replyMessageId)
    }

    private suspend fun startAnalysis(saveId: String, idea: String?, replyTo: Long) {
        val channel = channel() ?: return
        if (!hasKey()) return reply(channel, MSG_ADD_KEY, replyTo)
        val placeholder = api.sendMessage(channel, MSG_ANALYZING, html = false, replyTo = replyTo)
        // Linked before the job starts, so a reply to it keeps working even if it ends as a failure.
        repo.putLink(BotMessageLink(placeholder.messageId, saveId, LinkKind.ANALYSIS, null, clock()))
        launcher.launch(AnalysisJob.Analyze(saveId, idea, placeholder.messageId))
    }

    private suspend fun refineReplied(a: BotAction.RefineReplied) {
        val channel = channel() ?: return
        if (!hasKey()) return reply(channel, MSG_ADD_KEY, a.replyMessageId)
        val placeholder = api.sendMessage(channel, MSG_REVISING, html = false, replyTo = a.replyMessageId)
        repo.putLink(BotMessageLink(placeholder.messageId, a.saveId, LinkKind.ANALYSIS, null, clock()))
        launcher.launch(AnalysisJob.Refine(a.saveId, a.repliedText, a.instruction, placeholder.messageId))
    }

    private suspend fun markAnswered(promptMessageId: Long, saveId: String, link: BotMessageLink?) {
        val answered = link?.copy(answered = true)
            ?: BotMessageLink(promptMessageId, saveId, LinkKind.PROMPT, null, clock(), answered = true)
        repo.putLink(answered)
    }

    /** The database, else the pinned backup, else the tapped post's JSON (spec §7.4 step 1). */
    private suspend fun findSave(saveId: String, tapped: TgMessage?): SaveRecord? {
        repo.get(saveId)?.let { return it }
        quietly("restore from the backup") { restore() }
        repo.get(saveId)?.let { return it }
        return quietly("rebuild the save from its post") { rebuild(saveId, tapped) }
    }

    private suspend fun rebuild(saveId: String, tapped: TgMessage?): SaveRecord? {
        val jsonPost = tapped?.replyToMessage ?: return null
        val document = jsonPost.document ?: return null
        tmpDir.mkdirs()
        val file = File.createTempFile("rebuild-", ".json", tmpDir)
        try {
            api.downloadFile(document.fileId, file)
            val record = SaveRebuild.fromDocument(saveId, file.readText(), tapped, jsonPost, document, clock())
            repo.mergeAll(listOf(record), emptyList())
            return repo.get(saveId)
        } finally {
            file.delete()
        }
    }

    private suspend fun answer(callbackId: String, text: String?) {
        // An expired query (the phone was offline) fails harmlessly.
        quietly("answer the tap") { api.answerCallbackQuery(callbackId, text) }
    }

    private suspend fun reply(channel: Long, text: String, replyTo: Long?) {
        val posted = api.sendMessage(channel, text, html = false, replyTo = replyTo)
        repo.putLink(BotMessageLink(posted.messageId, null, LinkKind.OTHER, null, clock()))
    }

    private suspend fun channel(): Long? = channelId()

    private suspend fun <T> quietly(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("Couldn't $what (${e.javaClass.simpleName})")
        null
    }

    companion object {
        /** An unanswered prompt younger than this blocks a new one. */
        const val PROMPT_WAIT_MS = 60 * 60 * 1000L

        const val MSG_ADD_KEY_SHORT = "Add your OpenRouter key in QualityHoarder first"
        const val MSG_ADD_KEY = "Add your OpenRouter key in QualityHoarder (Settings) to use Analyze."
        const val MSG_ALREADY_WAITING = "Already waiting for your idea above."
        const val MSG_PROMPT = "💭 How should I analyze this video? Reply to this post with your own idea, " +
            "or pick one below. The video, caption and comments are always included."

        /** Builds "Your version" around the note saved with the reel. */
        const val BTN_WITH_NOTE = "Video + my note"

        /** No idea given: "Your version" suggests 3 directions. */
        const val BTN_NO_IDEA = "Video only, suggest ideas"
        const val MSG_LOST_TRACK = "I lost track of this one. Tap 🔍 Analyze again."
        const val MSG_ANALYZING = "⏳ Analyzing…"
        const val MSG_REVISING = "⏳ Revising…"
    }
}
