package com.qualityhoarder.ui.setup

import com.qualityhoarder.telegram.FakeTelegramApi
import com.qualityhoarder.telegram.TelegramException
import com.qualityhoarder.telegram.TgChat
import com.qualityhoarder.telegram.TgChatMember
import com.qualityhoarder.telegram.TgChatMemberUpdated
import com.qualityhoarder.telegram.TgUpdate
import com.qualityhoarder.telegram.TgUser
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelLinkPollerTest {
    private val channel = TgChat(-1001L, "channel", "Reel Vault")
    private val owner = TgUser(7L, false, "owner")
    private val bot = TgUser(99L, true, "vault_bot")

    private fun member(updateId: Long, status: String = "administrator", chat: TgChat = channel) =
        TgUpdate(updateId, myChatMember = TgChatMemberUpdated(chat, owner, TgChatMember(status, bot)))

    private val api = FakeTelegramApi()
    private val events = mutableListOf<String>()
    private val sleeps = mutableListOf<Long>()
    private val retrying = mutableListOf<Boolean>()

    private val store = object : ChannelLinkStore {
        var offset: Long? = 5L
        override suspend fun offset() = offset
        override suspend fun saveOffset(offset: Long) {
            events += "offset:$offset"
            this.offset = offset
        }
        override suspend fun saveChannel(chatId: Long, title: String?, ownerUserId: Long) {
            events += "channel:$chatId:$title:$ownerUserId"
        }
    }

    private fun poller() = ChannelLinkPoller(api, store, sleep = { sleeps += it }, onRetrying = { retrying += it })

    @Test fun linksWhenTheBotBecomesAChannelAdmin() = runTest {
        api.enqueue(listOf(member(5L, status = "left"), member(6L)))
        val outcome = poller().run()
        assertEquals(LinkOutcome.Linked(channel.id, "Reel Vault", owner.id), outcome)
        assertEquals(listOf("offset:6", "channel:-1001:Reel Vault:7", "offset:7"), events)
        assertEquals(listOf(FakeTelegramApi.Poll(5L, 30, listOf("my_chat_member"))), api.polls)
    }

    @Test fun keepsPollingFromTheSavedOffsetUntilLinked() = runTest {
        api.enqueue(emptyList())
        api.enqueue(listOf(member(5L, status = "member")))
        api.enqueue(listOf(member(6L, chat = TgChat(-5L, "supergroup", "A group"))))
        api.enqueue(listOf(member(7L)))
        val outcome = poller().run()
        assertEquals(LinkOutcome.Linked(channel.id, "Reel Vault", owner.id), outcome)
        assertEquals(listOf(5L, 5L, 6L, 7L), api.polls.map { it.offset })
        assertEquals(emptyList<Long>(), sleeps)
    }

    @Test fun conflictStopsPolling() = runTest {
        api.enqueueError(TelegramException(409, "Conflict: terminated by other getUpdates request", null))
        assertEquals(LinkOutcome.Conflict, poller().run())
        assertEquals(1, api.polls.size)
        assertEquals(emptyList<Long>(), sleeps)
    }

    @Test fun networkErrorsBackOffAndReportRetrying() = runTest {
        api.enqueueError(IOException("down"))
        api.enqueueError(TelegramException(502, "Bad Gateway", null))
        api.enqueue(listOf(member(5L)))
        assertEquals(LinkOutcome.Linked(channel.id, "Reel Vault", owner.id), poller().run())
        assertEquals(listOf(2_000L, 4_000L), sleeps)
        assertEquals(listOf(true, true, false), retrying)
    }
}
