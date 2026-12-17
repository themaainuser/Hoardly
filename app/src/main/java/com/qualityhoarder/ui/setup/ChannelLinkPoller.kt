package com.qualityhoarder.ui.setup

import com.qualityhoarder.bot.BotAction
import com.qualityhoarder.bot.ListenerBackoff
import com.qualityhoarder.bot.RouterContext
import com.qualityhoarder.bot.UpdateRouter
import com.qualityhoarder.telegram.TelegramApi
import com.qualityhoarder.telegram.TelegramException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay

sealed interface LinkOutcome {
    data class Linked(val chatId: Long, val title: String?, val ownerUserId: Long) : LinkOutcome

    /** Another poller (or a webhook) holds the bot. */
    data object Conflict : LinkOutcome
}

interface ChannelLinkStore {
    suspend fun offset(): Long?
    suspend fun saveOffset(offset: Long)
    suspend fun saveChannel(chatId: Long, title: String?, ownerUserId: Long)
}

/**
 * Setup's channel step: polls `my_chat_member` updates until the bot is made an admin of a
 * channel. The offset is stored as it goes, the channel before its own update's offset, so a
 * crash can only repeat the link, never lose it.
 *
 * Routes with no channel set, so a redo from Settings can link a different channel; the stored
 * one stays until a new link arrives.
 */
class ChannelLinkPoller(
    private val api: TelegramApi,
    private val store: ChannelLinkStore,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    /** true after each failed poll, false once a poll succeeds again. */
    private val onRetrying: (Boolean) -> Unit = {},
) {
    suspend fun run(): LinkOutcome {
        var failures = 0
        val context = RouterContext(channelId = null, ownerUserId = null) { null }
        while (true) {
            val updates = try {
                api.getUpdates(store.offset(), POLL_TIMEOUT_SEC, ALLOWED_UPDATES)
            } catch (e: CancellationException) {
                throw e
            } catch (e: TelegramException) {
                if (e.code == 409) return LinkOutcome.Conflict
                failures++
                onRetrying(true)
                sleep(ListenerBackoff.delayAfter(e, failures))
                continue
            } catch (e: Exception) {
                failures++
                onRetrying(true)
                sleep(ListenerBackoff.delayAfter(e, failures))
                continue
            }
            if (failures > 0) onRetrying(false)
            failures = 0
            for (u in updates) {
                val action = UpdateRouter.route(u, context)
                if (action is BotAction.ChannelLinked) {
                    store.saveChannel(action.chatId, action.title, action.ownerUserId)
                    store.saveOffset(u.updateId + 1)
                    return LinkOutcome.Linked(action.chatId, action.title, action.ownerUserId)
                }
                store.saveOffset(u.updateId + 1)
            }
        }
    }

    private companion object {
        const val POLL_TIMEOUT_SEC = 30
        val ALLOWED_UPDATES = listOf("my_chat_member")
    }
}
