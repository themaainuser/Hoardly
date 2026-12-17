package com.qualityhoarder.analysis

import com.qualityhoarder.core.Cost
import com.qualityhoarder.core.CostLedger
import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.save.SaveDocument
import com.qualityhoarder.save.toDocument
import com.qualityhoarder.telegram.TelegramApi
import com.qualityhoarder.telegram.TelegramException
import com.qualityhoarder.telegram.TgText
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

enum class JobOutcome { DONE, RETRY }

/**
 * The analysis worker's testable core (spec §7.4 steps 3–4). An analysis fetches the video,
 * samples it and deletes it at once, asks the model, cleans the text and posts it in place of the
 * placeholder. A refinement is text only. The paid answer is saved in [results] before posting, so
 * a retry after a Telegram failure only posts it, from the next unposted chunk. A failure before
 * anything is posted replaces the placeholder with a curated reason and re-links it as a PROMPT,
 * so a reply to it tries again; a failure after chunk 1 is posted goes in a reply instead, so the
 * posted part is never overwritten. Nothing raw from a server, and no secret, reaches a post or
 * the [log] (which gets class names only).
 */
class AnalysisJobRunner(
    private val repo: SaveRepository,
    private val telegram: TelegramApi,
    private val channelId: Long,
    private val model: VisionModel,
    private val video: VideoSource,
    private val sampler: MediaSampler,
    private val ledger: CostLedger,
    private val results: ResultStore,
    private val scheduleBackup: () -> Unit,
    /** A private temp folder for one analysis job's video. */
    private val workDir: (AnalysisJob.Analyze) -> File,
    private val clock: () -> Long,
    private val log: (String) -> Unit = {},
) {
    private val poster = AnalysisPoster(telegram, channelId, repo, clock)

    /** [attempt] is the worker's run attempt count, 0 for the first run. */
    suspend fun run(job: AnalysisJob, attempt: Int): JobOutcome {
        val placeholder = job.placeholderMessageId
        var progress: SavedResult? = guarded("read the saved answer") { results.readResult(placeholder) }
        try {
            val start = progress ?: SavedResult(answer(job) ?: return done(job) { fail(job, MSG_NOT_FOUND) }).also {
                progress = it
                save(placeholder, it)
            }
            poster.post(job, start) {
                progress = it
                save(placeholder, it)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = failureFor(e)
            val kind = (e as? ModelException)?.let { ": ${it.kind}" }.orEmpty()
            log("Analysis attempt ${attempt + 1} failed (${e.javaClass.simpleName}$kind)")
            if (failure.retryable && attempt < MAX_RETRIES) return JobOutcome.RETRY
            val posted = progress
            return done(job) {
                if (posted != null && posted.chunksPosted > 0) failAfter(job, posted, failure.reason) else fail(job, failure.reason)
            }
        }
        return done(job) { guard("schedule the backup") { scheduleBackup() } }
    }

    /** Replaces the placeholder with the failure text and makes it a prompt again. Never throws. */
    suspend fun fail(job: AnalysisJob, reason: String) = fail(job.saveId, job.placeholderMessageId, reason)

    /** As [fail] for a job known only by its save and placeholder (its stored payload was lost). */
    suspend fun fail(saveId: String?, placeholderMessageId: Long, reason: String) {
        guard("re-link the placeholder") {
            repo.putLink(BotMessageLink(placeholderMessageId, saveId, LinkKind.PROMPT, null, clock(), answered = false))
        }
        guard("post the failure") {
            telegram.editMessageText(channelId, placeholderMessageId, failureText(reason), html = false)
        }
    }

    /** Part of the answer is in the channel: say so in a reply to it, never over it. Never throws. */
    private suspend fun failAfter(job: AnalysisJob, posted: SavedResult, reason: String) {
        guard("post the failure reply") {
            val replyTo = posted.lastMessageId ?: job.placeholderMessageId
            val reply = telegram.sendMessage(channelId, partialFailureText(reason), html = false, replyTo = replyTo)
            repo.putLink(BotMessageLink(reply.messageId, job.saveId, LinkKind.PROMPT, null, clock(), answered = false))
        }
    }

    /** Ends the job: runs [last], then drops its saved answer. */
    private suspend fun done(job: AnalysisJob, last: suspend () -> Unit): JobOutcome {
        last()
        guard("delete the saved answer") { results.deleteResult(job.placeholderMessageId) }
        return JobOutcome.DONE
    }

    private suspend fun save(placeholder: Long, result: SavedResult) {
        guard("save the answer") { results.writeResult(placeholder, result) }
    }

    /** The model's cleaned answer, or null when the save is gone. */
    private suspend fun answer(job: AnalysisJob): String? = when (job) {
        is AnalysisJob.Analyze -> analyze(job)
        is AnalysisJob.Refine -> refine(job)
    }

    private suspend fun analyze(job: AnalysisJob.Analyze): String? {
        val save = repo.get(job.saveId) ?: return null
        val sample = sample(save, workDir(job))
        val prompt = AnalysisPrompt.build(documentOf(save), job.idea, sample.frames.size, sample.wav != null)
        return "🔍 " + finalText(ask { model.analyze(prompt, sample.frames, sample.wav) })
    }

    private suspend fun refine(job: AnalysisJob.Refine): String {
        val doc = job.saveId?.let { repo.get(it) }?.let(::documentOf)
        return "✏️ " + finalText(ask { model.refine(AnalysisPrompt.refine(job.repliedText, job.instruction, doc)) })
    }

    /** Calls the model and records what it cost, including a billed call that came back empty. */
    private suspend fun ask(call: suspend () -> ModelResult): ModelResult {
        val result = try {
            call()
        } catch (e: ModelException) {
            e.costUsd?.let { record(it) }
            throw e
        }
        record(result.costUsd)
        return result
    }

    private fun finalText(result: ModelResult): String =
        if (result.truncated) clean(result.text) + "\n\n" + CUT_OFF_LINE else clean(result.text)

    /** Frames and audio, or none when the video can't be had or read. The video is deleted either way. */
    private suspend fun sample(save: SaveRecord, dir: File): MediaSample = try {
        val file = video.fetch(save, dir)
        if (file == null) NO_SAMPLE else sampler.sample(file)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("Couldn't read the video (${e.javaClass.simpleName}); analyzing the text only")
        NO_SAMPLE
    } finally {
        dir.deleteRecursively()
    }

    /** A malformed stored comment list must not stop an analysis: it is dropped instead. */
    private fun documentOf(save: SaveRecord): SaveDocument = try {
        save.toDocument()
    } catch (e: Exception) {
        save.copy(commentsJson = null).toDocument()
    }

    /** The money is spent once the model has answered, so it is counted before posting. */
    private suspend fun record(costUsd: Double?) {
        guard("record the cost") { ledger.add(Cost.micros(costUsd)) }
    }

    private suspend fun guard(what: String, block: suspend () -> Unit) {
        guarded(what, block)
    }

    private suspend fun <T> guarded(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("Couldn't $what (${e.javaClass.simpleName})")
        null
    }

    private class Failure(val reason: String, val retryable: Boolean)

    private fun failureFor(e: Exception): Failure = when (e) {
        is ModelException -> when (e.kind) {
            ModelErrorKind.KEY_REJECTED -> Failure(MSG_KEY_REJECTED, false)
            ModelErrorKind.NO_CREDITS -> Failure(MSG_NO_CREDITS, false)
            ModelErrorKind.BUSY -> Failure(MSG_BUSY, true)
            ModelErrorKind.NETWORK -> Failure(MSG_NETWORK, true)
            ModelErrorKind.EMPTY -> Failure(MSG_EMPTY, false)
            ModelErrorKind.REFUSED -> Failure(MSG_REFUSED, false)
        }
        is TelegramException ->
            if (e.code == 429 || e.code >= 500) Failure(MSG_TELEGRAM_BUSY, true) else Failure(MSG_TELEGRAM_REFUSED, false)
        is IOException -> Failure(MSG_NETWORK, true)
        else -> Failure(MSG_UNEXPECTED, false)
    }

    companion object {
        /** Busy and network failures retry while the attempt count is below this. */
        const val MAX_RETRIES = 2

        const val MSG_KEY_REJECTED = "OpenRouter rejected the key"
        const val MSG_NO_CREDITS = "Out of OpenRouter credits"
        const val MSG_BUSY = "OpenRouter is busy"
        const val MSG_NETWORK = "Network problem"
        const val MSG_EMPTY = "No answer from the model"
        const val MSG_REFUSED = "OpenRouter refused the request"
        const val MSG_NOT_FOUND = "Save not found"
        const val MSG_NO_KEY = "No OpenRouter key in QualityHoarder"
        const val MSG_TELEGRAM_BUSY = "Telegram is busy"
        const val MSG_TELEGRAM_REFUSED = "Telegram refused the post"
        const val MSG_UNEXPECTED = "Something went wrong"

        private val NO_SAMPLE = MediaSample(emptyList(), null)

        fun failureText(reason: String) = "⚠️ Analysis failed: $reason. Reply here with your idea to try again."

        fun partialFailureText(reason: String) =
            "⚠️ Couldn't post the rest of the analysis: $reason. Reply here with your idea to try again."

        /** Ends an answer that stopped at the token limit (R13r-9). */
        const val CUT_OFF_LINE = "(The answer was cut off. Reply \"continue\" to get the rest.)"

        /** The model's text made safe: em dashes out, then only Telegram's HTML subset. */
        fun clean(text: String): String = TgText.sanitizeHtml(StyleGuard.clean(text.trim()))
    }
}
