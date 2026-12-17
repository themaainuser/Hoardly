package com.qualityhoarder.bot

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.telegram.TelegramApi
import com.qualityhoarder.telegram.TelegramException
import com.qualityhoarder.telegram.TgUpdate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Carries out a routed action. The bot controller (Task 13) implements it. */
interface ActionHandler {
    /**
     * Called inline on the polling loop, one update at a time, and must return quickly: the next
     * update waits for it. Long work (an analysis, an upload) must be launched in the handler's own
     * scope, not awaited here. A failure, including a stray CancellationException such as a
     * timeout, is logged and the update is skipped.
     */
    suspend fun handle(action: BotAction)
}

/**
 * Used until the bot controller (Task 13) is wired in. An Analyze tap or idea choice is answered
 * "Analysis isn't built yet", so the button stops spinning; every other action is dropped. A
 * failure is swallowed and only its class name is logged ([log]).
 */
class InterimActionHandler(
    private val api: TelegramApi,
    /** Never given secrets. */
    private val log: (String) -> Unit,
) : ActionHandler {
    override suspend fun handle(action: BotAction) {
        val callbackId = when (action) {
            is BotAction.AnalyzeTapped -> action.callbackId
            is BotAction.IdeaChosen -> action.callbackId
            else -> return
        }
        try {
            api.answerCallbackQuery(callbackId, MSG_NOT_BUILT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Couldn't answer the tap (${e.javaClass.simpleName})")
        }
    }

    companion object {
        const val MSG_NOT_BUILT = "Analysis isn't built yet"
    }
}

/** What the listener does with one update. */
sealed interface ListenerStep {
    /** A callback that isn't ours to act on: answer it with no text so the button stops spinning. */
    data class AnswerCallback(val callbackId: String) : ListenerStep
    data class Dispatch(val action: BotAction) : ListenerStep
    data object Skip : ListenerStep
}

/** Pure: the listener's per-update decisions. */
object ListenerDecisions {
    /** The message ids whose links the router may look up: the post and its reply target, or the tapped message. */
    fun linkIdsFor(u: TgUpdate): Set<Long> = buildSet {
        u.channelPost?.let { post ->
            add(post.messageId)
            post.replyToMessage?.let { add(it.messageId) }
        }
        u.callbackQuery?.message?.let { add(it.messageId) }
    }

    /** Routes [u] with the links pre-fetched for [linkIdsFor]. */
    fun decide(
        u: TgUpdate,
        channelId: Long?,
        ownerUserId: Long?,
        links: Map<Long, BotMessageLink>,
    ): ListenerStep = when (val action = UpdateRouter.route(u, RouterContext(channelId, ownerUserId, links::get))) {
        is BotAction.IgnoredCallback -> ListenerStep.AnswerCallback(action.callbackId)
        is BotAction.Ignore -> ListenerStep.Skip
        else -> ListenerStep.Dispatch(action)
    }
}

/** Pure: how long to wait after a failed poll. */
object ListenerBackoff {
    const val CONFLICT_DELAY_MS = 30_000L
    const val MAX_DELAY_MS = 60_000L
    private const val FIRST_DELAY_MS = 2_000L

    /** 2, 4, 8 … 60 s for the [failures]th failure in a row (1-based). */
    fun delayMs(failures: Int): Long {
        if (failures <= 0) return 0L
        // 2 s shifted 5 times is 64 s, already past the cap, so larger shifts are never needed.
        return minOf(MAX_DELAY_MS, FIRST_DELAY_MS shl (minOf(failures, 6) - 1))
    }

    /** A 409 means another poller holds the bot: wait 30 s. A 429's retry_after is honoured. */
    fun delayAfter(e: Exception, failures: Int): Long = when {
        e is TelegramException && e.code == 409 -> CONFLICT_DELAY_MS
        e is TelegramException && e.retryAfterSec != null -> maxOf(e.retryAfterSec * 1000L, delayMs(failures))
        else -> delayMs(failures)
    }
}

data class ListenerConfig(val channelId: Long?, val ownerUserId: Long?, val offset: Long?)

interface ListenerStore {
    suspend fun read(): ListenerConfig
    suspend fun saveOffset(offset: Long)
}

/**
 * Long-polls `getUpdates` and hands each update to [handler]. The offset is stored after each
 * update, so a restart never handles an update twice. One failing update never stops the loop.
 */
class ListenerLoop(
    private val api: TelegramApi,
    private val store: ListenerStore,
    private val linkOf: suspend (Long) -> BotMessageLink?,
    private val handler: ActionHandler,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    /** Told about an update that failed; never given secrets, but log only the class name. */
    private val onUpdateError: (Throwable) -> Unit = {},
) {
    private var failures = 0

    /** Runs until the channel is no longer set up, or until cancelled. */
    suspend fun run() {
        while (true) {
            val waitMs = try {
                pollOnce() ?: return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                ListenerBackoff.delayAfter(e, failures)
            }
            if (waitMs > 0) sleep(waitMs)
        }
    }

    /** One poll; null when the listener should stop, else how long to wait before the next one. */
    private suspend fun pollOnce(): Long? {
        val config = store.read()
        if (config.channelId == null) return null
        val updates = api.getUpdates(config.offset, POLL_TIMEOUT_SEC, ALLOWED_UPDATES)
        failures = 0
        for (u in updates) {
            handleOne(u, config)
            store.saveOffset(u.updateId + 1)
        }
        return 0L
    }

    private suspend fun handleOne(u: TgUpdate, config: ListenerConfig) {
        try {
            val links = buildMap {
                for (id in ListenerDecisions.linkIdsFor(u)) linkOf(id)?.let { put(id, it) }
            }
            when (val step = ListenerDecisions.decide(u, config.channelId, config.ownerUserId, links)) {
                is ListenerStep.AnswerCallback -> api.answerCallbackQuery(step.callbackId)
                is ListenerStep.Dispatch -> handler.handle(step.action)
                ListenerStep.Skip -> Unit
            }
        } catch (e: CancellationException) {
            // Rethrows only when the loop itself is being cancelled; a handler's own timeout or
            // stray cancellation is just a failed update.
            currentCoroutineContext().ensureActive()
            onUpdateError(e)
        } catch (e: Exception) {
            onUpdateError(e)
        }
    }

    companion object {
        const val POLL_TIMEOUT_SEC = 50
        val ALLOWED_UPDATES = listOf("channel_post", "callback_query", "my_chat_member")
    }
}
