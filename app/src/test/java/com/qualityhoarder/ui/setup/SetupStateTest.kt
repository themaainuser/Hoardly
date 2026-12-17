package com.qualityhoarder.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupStateTest {
    /** Bot, channel and Instagram done; the OpenAI key and permissions not. */
    private val atOpenAi = SetupUiState(loaded = true, botDone = true, channelDone = true, instagramDone = true)

    @Test fun stepsRunInOrderUpToTheOpenAiStep() {
        assertEquals(SetupStep.BOT, SetupUiState().firstIncomplete)
        assertEquals(SetupStep.CHANNEL, SetupUiState(botDone = true).firstIncomplete)
        assertEquals(SetupStep.OPENAI, atOpenAi.firstIncomplete)
        assertFalse(atOpenAi.allDone)
    }

    @Test fun skippingOpenAiMovesOnToPermissions() {
        val skipped = atOpenAi.copy(openAiSkipped = true)
        assertEquals(SetupStep.PERMISSIONS, skipped.firstIncomplete)
        assertFalse(skipped.allDone)
    }

    @Test fun setupIsDoneWithoutAnOpenAiKey() {
        val done = atOpenAi.copy(openAiSkipped = true, permissionsDone = true)
        assertTrue(done.allDone)
        assertNull(done.firstIncomplete)
        // The skip lives only in memory; once permissions are recorded the key is still not required.
        assertTrue(atOpenAi.copy(permissionsDone = true).allDone)
    }

    @Test fun aSavedKeyStillCountsAsDone() {
        val withKey = atOpenAi.copy(openAiDone = true)
        assertEquals(SetupStep.PERMISSIONS, withKey.firstIncomplete)
        assertTrue(withKey.copy(permissionsDone = true).allDone)
    }

    @Test fun requiredStepsStillGateSetup() {
        val noInstagram = SetupUiState(botDone = true, channelDone = true, openAiDone = true, permissionsDone = true)
        assertFalse(noInstagram.allDone)
        assertEquals(SetupStep.INSTAGRAM, noInstagram.firstIncomplete)
    }

    @Test fun openAiIsTheOnlyOptionalStep() =
        assertEquals(listOf(SetupStep.OPENAI), SetupStep.entries.filter { it.optional })

    // ---- F6: "Check again" after a failed backup check ----

    private val linkedButCheckFailed =
        SetupUiState(botDone = true, channelDone = true, notice = "Couldn't check your channel for a backup")

    @Test fun checkAgainIsOfferedWhenTheBackupCheckFailedForALinkedChannel() =
        assertTrue(linkedButCheckFailed.canCheckChannelAgain)

    @Test fun checkAgainIsNotOfferedOtherwise() {
        assertFalse(linkedButCheckFailed.copy(notice = "Restored 3 saves from your channel").canCheckChannelAgain)
        assertFalse(linkedButCheckFailed.copy(notice = null).canCheckChannelAgain)
        assertFalse(linkedButCheckFailed.copy(channelDone = false).canCheckChannelAgain)
        assertFalse(linkedButCheckFailed.copy(channelPhase = ChannelPhase.RESTORING).canCheckChannelAgain)
        assertFalse(linkedButCheckFailed.copy(channelPhase = ChannelPhase.WAITING).canCheckChannelAgain)
    }

    @Test fun settingsSummaryForAMissingKeySaysItIsNeededForAnalyze() {
        assertEquals("Not set (needed for Analyze)", stepSummary(SetupStep.OPENAI, SetupUiState()))
        assertEquals("Key saved", stepSummary(SetupStep.OPENAI, SetupUiState(openAiDone = true)))
    }
}
