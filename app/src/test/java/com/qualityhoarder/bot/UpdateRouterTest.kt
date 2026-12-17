package com.qualityhoarder.bot

import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.LinkKind
import com.qualityhoarder.telegram.TgCallbackQuery
import com.qualityhoarder.telegram.TgChat
import com.qualityhoarder.telegram.TgChatMember
import com.qualityhoarder.telegram.TgChatMemberUpdated
import com.qualityhoarder.telegram.TgMessage
import com.qualityhoarder.telegram.TgUpdate
import com.qualityhoarder.telegram.TgUser
import com.qualityhoarder.testing.link
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRouterTest {
    private val channel = TgChat(-1001L, "channel", "Hoard")
    private val owner = TgUser(7L, false, "owner")
    private val bot = TgUser(99L, true, "bot")

    private fun ctx(
        channelId: Long? = channel.id,
        ownerId: Long? = owner.id,
        links: List<BotMessageLink> = emptyList(),
    ) = RouterContext(channelId, ownerId) { id -> links.firstOrNull { it.messageId == id } }

    private fun msg(
        id: Long, text: String? = null, chat: TgChat = channel, date: Long = 1000L,
        reply: TgMessage? = null, caption: String? = null,
    ) = TgMessage(id, chat, date, text, caption, null, null, reply, null)

    private fun callback(data: String?, from: TgUser = owner, message: TgMessage? = msg(50L, date = 1000L)) =
        TgUpdate(1L, callbackQuery = TgCallbackQuery("cb", from, message, data))

    private fun post(m: TgMessage) = TgUpdate(1L, channelPost = m)

    private fun member(chat: TgChat = channel, status: String = "administrator", user: TgUser = bot) =
        TgUpdate(1L, myChatMember = TgChatMemberUpdated(chat, owner, TgChatMember(status, user)))

    // 1. my_chat_member
    @Test fun channelLinkedWhenNoChannelYet() {
        assertEquals(
            BotAction.ChannelLinked(channel.id, "Hoard", owner.id),
            UpdateRouter.route(member(), ctx(channelId = null)),
        )
    }

    @Test fun channelLinkedIsIdempotentForSameChannel() {
        assertEquals(
            BotAction.ChannelLinked(channel.id, "Hoard", owner.id),
            UpdateRouter.route(member(), ctx(channelId = channel.id)),
        )
    }

    @Test fun myChatMemberIgnoredForOtherExistingChannel() {
        assertTrue(UpdateRouter.route(member(), ctx(channelId = -5L)) is BotAction.Ignore)
    }

    @Test fun myChatMemberIgnoredWhenNotAdminChannelOrBot() {
        assertTrue(UpdateRouter.route(member(status = "member"), ctx(channelId = null)) is BotAction.Ignore)
        assertTrue(UpdateRouter.route(member(chat = TgChat(-2L, "group", "g")), ctx(channelId = null)) is BotAction.Ignore)
        assertTrue(UpdateRouter.route(member(user = owner), ctx(channelId = null)) is BotAction.Ignore)
    }

    // 2. analyze tapped
    @Test fun analyzeTappedFromOwner() {
        val m = msg(50L)
        assertEquals(BotAction.AnalyzeTapped("cb", "s1", m), UpdateRouter.route(callback("an:s1", message = m), ctx()))
    }

    @Test fun analyzeTappedOnInaccessibleMessageKeepsIt() {
        val m = msg(50L, date = 0L)
        assertEquals(BotAction.AnalyzeTapped("cb", "s1", m), UpdateRouter.route(callback("an:s1", message = m), ctx()))
    }

    // 3. callback guards
    @Test fun nonOwnerCallbackIgnored() {
        assertEquals(BotAction.IgnoredCallback("cb"), UpdateRouter.route(callback("an:s1", from = TgUser(8L)), ctx()))
    }

    @Test fun nullOwnerCallbackIgnored() {
        assertEquals(BotAction.IgnoredCallback("cb"), UpdateRouter.route(callback("an:s1"), ctx(ownerId = null)))
    }

    @Test fun callbackFromOtherChatOrNoMessageIgnored() {
        val other = msg(50L, chat = TgChat(-9L, "channel", "x"))
        assertEquals(BotAction.IgnoredCallback("cb"), UpdateRouter.route(callback("an:s1", message = other), ctx()))
        assertEquals(BotAction.IgnoredCallback("cb"), UpdateRouter.route(callback("an:s1", message = null), ctx()))
    }

    // 4. idea chosen
    @Test fun ideaChosenNoteAndNone() {
        val m = msg(55L)
        assertEquals(
            BotAction.IdeaChosen("cb", "s1", true, 55L),
            UpdateRouter.route(callback("idea:s1:note", message = m), ctx()),
        )
        assertEquals(
            BotAction.IdeaChosen("cb", "s1", false, 55L),
            UpdateRouter.route(callback("idea:s1:none", message = m), ctx()),
        )
    }

    // 8 (callback part). malformed
    @Test fun malformedOrLongCallbackDataIgnored() {
        listOf(
            null, "", "an:", "an:a:b", "idea:s1", "idea:s1:maybe", "idea::note", "idea:a:b:note",
            "zz:s1", "an:" + "x".repeat(70),
        ).forEach {
            assertEquals("data=$it", BotAction.IgnoredCallback("cb"), UpdateRouter.route(callback(it), ctx()))
        }
    }

    @Test fun callbackDataOver64BytesIgnoredEvenIfShapeValid() {
        // 30 two-byte chars = 60 bytes for the id plus "an:" = 63 ok; 31 chars = 65 bytes -> ignored
        assertTrue(UpdateRouter.route(callback("an:" + "é".repeat(30)), ctx()) is BotAction.AnalyzeTapped)
        assertEquals(
            BotAction.IgnoredCallback("cb"),
            UpdateRouter.route(callback("an:" + "é".repeat(31)), ctx()),
        )
    }

    // 5. replies to links
    @Test fun replyToPromptIsIdeaReplied() {
        val prompt = msg(60L, "💭 What's your idea")
        val c = ctx(links = listOf(link(messageId = 60L, saveId = "s1", kind = LinkKind.PROMPT)))
        assertEquals(
            BotAction.IdeaReplied("s1", 60L, 70L, "make it a series"),
            UpdateRouter.route(post(msg(70L, "make it a series", reply = prompt)), c),
        )
    }

    @Test fun replyToPromptUsesCaptionWhenNoText() {
        val prompt = msg(60L, "💭 x")
        val c = ctx(links = listOf(link(messageId = 60L, saveId = "s1", kind = LinkKind.PROMPT)))
        assertEquals(
            BotAction.IdeaReplied("s1", 60L, 70L, "cap"),
            UpdateRouter.route(post(msg(70L, null, reply = prompt, caption = "cap")), c),
        )
    }

    @Test fun replyToPromptWithNullSaveIdIgnored() {
        val prompt = msg(60L, "💭 x")
        val c = ctx(links = listOf(link(messageId = 60L, saveId = null, kind = LinkKind.PROMPT)))
        assertTrue(UpdateRouter.route(post(msg(70L, "idea", reply = prompt)), c) is BotAction.Ignore)
    }

    @Test fun replyToAnalysisIsRefineReplied() {
        val analysis = msg(61L, "analysis text")
        val c = ctx(links = listOf(link(messageId = 61L, saveId = "s1", kind = LinkKind.ANALYSIS, openAiResponseId = "resp_1")))
        assertEquals(
            BotAction.RefineReplied("s1", 61L, 71L, "go deeper", "resp_1", "analysis text"),
            UpdateRouter.route(post(msg(71L, "go deeper", reply = analysis)), c),
        )
    }

    @Test fun replyToAnalysisFallsBackToCaptionThenEmpty() {
        val c = ctx(links = listOf(link(messageId = 61L, saveId = "s1", kind = LinkKind.ANALYSIS, openAiResponseId = "r")))
        val withCaption = msg(61L, null, caption = "cap")
        val bare = msg(61L, null)
        assertEquals(
            "cap",
            (UpdateRouter.route(post(msg(71L, "x", reply = withCaption)), c) as BotAction.RefineReplied).repliedText,
        )
        assertEquals(
            "",
            (UpdateRouter.route(post(msg(71L, "x", reply = bare)), c) as BotAction.RefineReplied).repliedText,
        )
    }

    // 6. ignores
    @Test fun postWithoutReplyIsOwnerNote() {
        assertEquals(BotAction.Ignore("owner note"), UpdateRouter.route(post(msg(80L, "hello")), ctx()))
    }

    @Test fun replyToJsonVideoBackupOtherIgnored() {
        listOf(LinkKind.JSON, LinkKind.VIDEO, LinkKind.BACKUP, LinkKind.OTHER).forEach { kind ->
            val c = ctx(links = listOf(link(messageId = 62L, saveId = "s1", kind = kind)))
            val r = UpdateRouter.route(post(msg(72L, "hi", reply = msg(62L, "💭 whatever"))), c)
            assertTrue("kind=$kind", r is BotAction.Ignore)
        }
    }

    @Test fun ownPostIgnoredBeforeReplyLogic() {
        val prompt = msg(60L, "💭 x")
        val c = ctx(
            links = listOf(
                link(messageId = 60L, saveId = "s1", kind = LinkKind.PROMPT),
                link(messageId = 73L, saveId = "s1", kind = LinkKind.ANALYSIS),
            ),
        )
        assertEquals(BotAction.Ignore("own post"), UpdateRouter.route(post(msg(73L, "bot said", reply = prompt)), c))
    }

    @Test fun blankReplyIgnored() {
        val prompt = msg(60L, "💭 x")
        val c = ctx(links = listOf(link(messageId = 60L, saveId = "s1", kind = LinkKind.PROMPT)))
        assertEquals(BotAction.Ignore("empty reply"), UpdateRouter.route(post(msg(70L, "   ", reply = prompt)), c))
        assertEquals(BotAction.Ignore("empty reply"), UpdateRouter.route(post(msg(70L, null, reply = prompt)), c))
    }

    // 7. unknown links
    @Test fun unknownLinkWithIdeaPromptTextIsLostTrack() {
        assertEquals(
            BotAction.LostTrack(74L),
            UpdateRouter.route(post(msg(74L, "my idea", reply = msg(63L, "💭 What's your idea"))), ctx()),
        )
    }

    @Test fun unknownLinkWithAnalysisOrEditPrefixIsRefineWithNulls() {
        listOf("🔍 Analysis", "✏️ Refined").forEach { prefix ->
            val r = UpdateRouter.route(post(msg(75L, "tighten it", reply = msg(64L, "$prefix body"))), ctx())
            assertEquals(BotAction.RefineReplied(null, 64L, 75L, "tighten it", null, "$prefix body"), r)
        }
    }

    @Test fun unknownLinkWithOtherTextIgnored() {
        assertTrue(UpdateRouter.route(post(msg(76L, "hi", reply = msg(65L, "random"))), ctx()) is BotAction.Ignore)
    }

    // 8. other chats / plain messages
    @Test fun channelPostFromOtherChatIgnored() {
        val other = TgChat(-9L, "channel", "x")
        assertTrue(UpdateRouter.route(post(msg(80L, "hi", chat = other)), ctx()) is BotAction.Ignore)
        assertTrue(UpdateRouter.route(post(msg(80L, "hi")), ctx(channelId = null)) is BotAction.Ignore)
    }

    @Test fun plainPrivateMessageIgnored() {
        val priv = TgChat(7L, "private")
        assertTrue(UpdateRouter.route(TgUpdate(1L, message = msg(1L, "hi", chat = priv)), ctx()) is BotAction.Ignore)
    }

    @Test fun emptyUpdateIgnored() {
        assertTrue(UpdateRouter.route(TgUpdate(1L), ctx()) is BotAction.Ignore)
    }
}
