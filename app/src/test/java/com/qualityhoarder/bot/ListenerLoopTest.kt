package com.qualityhoarder.bot

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.telegram.FakeTelegramApi
import com.qualityhoarder.telegram.TelegramException
import com.qualityhoarder.telegram.TgCallbackQuery
import com.qualityhoarder.telegram.TgChat
import com.qualityhoarder.telegram.TgChatMember
import com.qualityhoarder.telegram.TgChatMemberUpdated
import com.qualityhoarder.telegram.TgMessage
import com.qualityhoarder.telegram.TgUpdate
import com.qualityhoarder.telegram.TgUser
import com.qualityhoarder.testing.link
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private val channel = TgChat(-1001L, "channel", "Reel Vault")
private val owner = TgUser(7L, false, "owner")
private val stranger = TgUser(8L, false, "someone")
private val bot = TgUser(99L, true, "vault_bot")

private fun msg(id: Long, text: String? = null, reply: TgMessage? = null) =
    TgMessage(id, channel, 1000L, text, null, null, null, reply, null)

private fun post(updateId: Long, m: TgMessage) = TgUpdate(updateId, channelPost = m)

private fun callback(updateId: Long, data: String, from: TgUser = owner, message: TgMessage? = msg(11L)) =
    TgUpdate(updateId, callbackQuery = TgCallbackQuery("cb$updateId", from, message, data))

private fun adminAdded(updateId: Long) =
    TgUpdate(updateId, myChatMember = TgChatMemberUpdated(channel, owner, TgChatMember("administrator", bot)))

class ListenerDecisionsTest {
    @Test fun channelPostNeedsItsOwnAndItsRepliedToLinks() {
        val u = post(1L, msg(30L, "idea", reply = msg(20L)))
        assertEquals(setOf(30L, 20L), ListenerDecisions.linkIdsFor(u))
    }

    @Test fun channelPostWithoutReplyNeedsOnlyItsOwnLink() =
        assertEquals(setOf(30L), ListenerDecisions.linkIdsFor(post(1L, msg(30L, "note"))))

    @Test fun callbackNeedsTheTappedMessageLink() =
        assertEquals(setOf(11L), ListenerDecisions.linkIdsFor(callback(1L, "an:s1", message = msg(11L))))

    @Test fun callbackWithoutMessageNeedsNoLinks() =
        assertEquals(emptySet<Long>(), ListenerDecisions.linkIdsFor(callback(1L, "an:s1", message = null)))

    @Test fun memberUpdateNeedsNoLinks() =
        assertEquals(emptySet<Long>(), ListenerDecisions.linkIdsFor(adminAdded(1L)))

    @Test fun ignoredCallbackIsAnsweredWithoutText() {
        val step = ListenerDecisions.decide(callback(1L, "an:s1", from = stranger), channel.id, owner.id, emptyMap())
        assertEquals(ListenerStep.AnswerCallback("cb1"), step)
    }

    @Test fun ownerTapIsDispatched() {
        val step = ListenerDecisions.decide(callback(1L, "an:s1"), channel.id, owner.id, emptyMap())
        assertTrue(step is ListenerStep.Dispatch && step.action is BotAction.AnalyzeTapped)
    }

    @Test fun replyToPromptUsesThePrefetchedLinks() {
        val links = mapOf(20L to link(messageId = 20L, saveId = "s1", kind = LinkKind.PROMPT))
        val step = ListenerDecisions.decide(post(1L, msg(30L, "for my page", reply = msg(20L))), channel.id, owner.id, links)
        assertEquals(ListenerStep.Dispatch(BotAction.IdeaReplied("s1", 20L, 30L, "for my page")), step)
    }

    @Test fun ownPostIsSkipped() {
        val links = mapOf(30L to link(messageId = 30L, kind = LinkKind.ANALYSIS))
        val step = ListenerDecisions.decide(post(1L, msg(30L, "🔍 Analysis", reply = msg(20L))), channel.id, owner.id, links)
        assertEquals(ListenerStep.Skip, step)
    }

    @Test fun ownerNoteIsSkipped() =
        assertEquals(ListenerStep.Skip, ListenerDecisions.decide(post(1L, msg(30L, "note")), channel.id, owner.id, emptyMap()))

    @Test fun channelLinkedIsDispatched() {
        val step = ListenerDecisions.decide(adminAdded(1L), channel.id, owner.id, emptyMap())
        assertEquals(ListenerStep.Dispatch(BotAction.ChannelLinked(channel.id, "Reel Vault", owner.id)), step)
    }
}

class ListenerBackoffTest {
    @Test fun doublesFromTwoSecondsUpToSixty() =
        assertEquals(
            listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L),
            (1..7).map { ListenerBackoff.delayMs(it) },
        )

    @Test fun manyFailuresNeverOverflow() {
        assertEquals(60_000L, ListenerBackoff.delayMs(1_000))
        assertEquals(60_000L, ListenerBackoff.delayMs(Int.MAX_VALUE))
    }

    @Test fun networkErrorUsesTheSchedule() =
        assertEquals(8_000L, ListenerBackoff.delayAfter(IOException("down"), 3))

    @Test fun conflictWaitsThirtySeconds() {
        assertEquals(30_000L, ListenerBackoff.delayAfter(TelegramException(409, "Conflict", null), 1))
        assertEquals(30_000L, ListenerBackoff.delayAfter(TelegramException(409, "Conflict", null), 9))
    }

    @Test fun retryAfterIsHonouredWhenLonger() {
        assertEquals(45_000L, ListenerBackoff.delayAfter(TelegramException(429, "Too Many Requests", 45), 1))
        assertEquals(60_000L, ListenerBackoff.delayAfter(TelegramException(429, "Too Many Requests", 1), 6))
    }
}

class ListenerLoopTest {
    private val events = mutableListOf<String>()
    private val api = FakeTelegramApi().apply { onAnswer = { events += "answer:$it" } }
    private val sleeps = mutableListOf<Long>()
    private val linkLookups = mutableListOf<Long>()

    private inner class Store(var config: ListenerConfig) : ListenerStore {
        override suspend fun read() = config
        override suspend fun saveOffset(offset: Long) {
            events += "offset:$offset"
            config = config.copy(offset = offset)
        }
    }

    private val store = Store(ListenerConfig(channel.id, owner.id, offset = 10L))
    private var failOn: Long? = null

    private val handler = object : ActionHandler {
        override suspend fun handle(action: BotAction) {
            events += "handle:${action::class.simpleName}"
            if (action is BotAction.AnalyzeTapped && action.callbackId == "cb$failOn") throw IllegalStateException("boom")
        }
    }

    private val links = mapOf<Long, BotMessageLink>(
        20L to link(messageId = 20L, saveId = "s1", kind = LinkKind.PROMPT),
        40L to link(messageId = 40L, saveId = "s1", kind = LinkKind.ANALYSIS),
    )

    private fun loop() = ListenerLoop(
        api = api,
        store = store,
        linkOf = { id -> linkLookups += id; links[id] },
        handler = handler,
        sleep = { sleeps += it },
    )

    /** Runs the loop until the fake API's script ends. */
    private suspend fun runUntilScriptEnds() {
        try {
            loop().run()
            fail("expected the script to end the loop")
        } catch (e: CancellationException) {
            // The loop rethrows cancellation: the script has ended.
        }
    }

    @Test fun pollsWithTheStoredOffsetFiftySecondsAndTheThreeUpdateTypes() = runTest {
        api.enqueue(emptyList())
        runUntilScriptEnds()
        assertEquals(
            FakeTelegramApi.Poll(10L, 50, listOf("channel_post", "callback_query", "my_chat_member")),
            api.polls.first(),
        )
    }

    @Test fun storesTheOffsetAfterEachUpdateIsHandled() = runTest {
        api.enqueue(
            listOf(
                post(10L, msg(30L, "for my page", reply = msg(20L))),
                callback(11L, "an:s1", from = stranger),
                post(12L, msg(40L, "own analysis post")),
            ),
        )
        runUntilScriptEnds()
        assertEquals(
            listOf("handle:IdeaReplied", "offset:11", "answer:cb11", "offset:12", "offset:13"),
            events,
        )
        assertEquals(listOf("cb11" to null), api.answered)
        assertEquals(listOf(10L, 13L), api.polls.map { it.offset })
    }

    @Test fun prefetchesLinksForThePostAndItsReply() = runTest {
        api.enqueue(listOf(post(10L, msg(30L, "for my page", reply = msg(20L)))))
        runUntilScriptEnds()
        assertEquals(setOf(30L, 20L), linkLookups.toSet())
    }

    @Test fun aFailingHandlerDoesNotStopTheLoopOrTheOffset() = runTest {
        failOn = 10L
        api.enqueue(listOf(callback(10L, "an:s1"), callback(11L, "an:s2")))
        runUntilScriptEnds()
        assertEquals(
            listOf("handle:AnalyzeTapped", "offset:11", "handle:AnalyzeTapped", "offset:12"),
            events,
        )
        assertEquals(listOf(10L, 12L), api.polls.map { it.offset })
        assertEquals(emptyList<Long>(), sleeps)
    }

    @Test fun networkErrorsBackOffAndASuccessResetsTheSchedule() = runTest {
        api.enqueueError(IOException("down"))
        api.enqueueError(IOException("down"))
        api.enqueueError(IOException("down"))
        api.enqueue(emptyList())
        api.enqueueError(IOException("down"))
        api.enqueueError(TelegramException(409, "Conflict: terminated by other getUpdates request", null))
        runUntilScriptEnds()
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 2_000L, 30_000L), sleeps)
    }

    @Test fun anUnexpectedPollErrorAlsoBacksOff() = runTest {
        api.enqueueError(IllegalStateException("odd"))
        runUntilScriptEnds()
        assertEquals(listOf(2_000L), sleeps)
    }

    @Test fun stopsWhenTheChannelIsMissing() = runTest {
        store.config = store.config.copy(channelId = null)
        loop().run()
        assertTrue(api.polls.isEmpty())
    }

    private fun handlerThrowing(block: suspend () -> Unit) = object : ActionHandler {
        override suspend fun handle(action: BotAction) {
            events += "handle:${action::class.simpleName}"
            block()
        }
    }

    private fun loopWith(h: ActionHandler) =
        ListenerLoop(api, store, { null }, h, sleep = { sleeps += it }, onUpdateError = { events += "error:${it::class.simpleName}" })

    @Test fun aStrayCancellationFromTheHandlerDoesNotEndTheLoop() = runTest {
        api.enqueue(listOf(callback(10L, "an:s1"), callback(11L, "an:s2")))
        try {
            loopWith(handlerThrowing { throw CancellationException("not ours") }).run()
            fail("expected the script to end the loop")
        } catch (e: CancellationException) {
            assertEquals("script finished", e.message)
        }
        assertEquals(
            listOf(
                "handle:AnalyzeTapped", "error:CancellationException", "offset:11",
                "handle:AnalyzeTapped", "error:CancellationException", "offset:12",
            ),
            events,
        )
        assertEquals(listOf(10L, 12L), api.polls.map { it.offset })
    }

    @Test fun aHandlerTimeoutDoesNotEndTheLoop() = runTest {
        api.enqueue(listOf(callback(10L, "an:s1")))
        try {
            loopWith(handlerThrowing { withTimeout(1) { delay(10_000) } }).run()
            fail("expected the script to end the loop")
        } catch (e: CancellationException) {
            assertEquals("script finished", e.message)
        }
        assertEquals(listOf("handle:AnalyzeTapped", "error:TimeoutCancellationException", "offset:11"), events)
    }

    @Test fun cancellingTheLoopStillStopsItInsideAHandler() = runTest {
        api.enqueue(listOf(callback(10L, "an:s1")))
        val inHandler = CompletableDeferred<Unit>()
        val job = launch {
            loopWith(handlerThrowing {
                inHandler.complete(Unit)
                awaitCancellation()
            }).run()
        }
        inHandler.await()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf("handle:AnalyzeTapped"), events)
        assertEquals(1, api.polls.size)
    }
}
