package com.qualityhoarder.bot

import com.qualityhoarder.telegram.FakeTelegramApi
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterimActionHandlerTest {
    private val api = FakeTelegramApi()
    private val logged = mutableListOf<String>()
    private val handler = InterimActionHandler(api, log = { logged += it })

    @Test fun analyzeTapIsAnsweredThatAnalysisIsNotBuiltYet() = runTest {
        handler.handle(BotAction.AnalyzeTapped("cb-1", "save-1", null))
        assertEquals(listOf("cb-1" to "Analysis isn't built yet"), api.answered)
    }

    @Test fun ideaChoiceIsAnsweredToo() = runTest {
        handler.handle(BotAction.IdeaChosen("cb-2", "save-1", useNote = true, promptMessageId = 7L))
        assertEquals(listOf("cb-2" to "Analysis isn't built yet"), api.answered)
    }

    @Test fun everyOtherActionDoesNothing() = runTest {
        listOf(
            BotAction.ChannelLinked(-100L, "Vault", 1L),
            BotAction.IdeaReplied("save-1", 7L, 8L, "an idea"),
            BotAction.RefineReplied("save-1", 9L, 10L, "shorter", null, "🔍 analysis"),
            BotAction.LostTrack(11L),
            BotAction.IgnoredCallback("cb-3"),
            BotAction.Ignore("other chat"),
        ).forEach { handler.handle(it) }
        assertTrue(api.answered.isEmpty())
        assertTrue(logged.isEmpty())
    }

    @Test fun aFailedAnswerIsSwallowedAndOnlyItsClassNameIsLogged() = runTest {
        api.onAnswer = { throw IOException("https://api.telegram.org/bot123:SECRET/answerCallbackQuery") }
        handler.handle(BotAction.AnalyzeTapped("cb-4", "save-1", null))
        assertEquals(1, logged.size)
        assertTrue(logged.single(), logged.single().contains("IOException"))
        assertFalse(logged.single(), logged.single().contains("SECRET"))
    }
}
