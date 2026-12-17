package com.qualityhoarder.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupStateTest {
    /** Bot, channel and Instagram done; the OpenRouter key and permissions not. */
    private val atOpenRouter = SetupUiState(loaded = true, botDone = true, channelDone = true, instagramDone = true)

    @Test fun stepsRunInOrderUpToTheOpenRouterStep() {
        assertEquals(SetupStep.BOT, SetupUiState().firstIncomplete)
        assertEquals(SetupStep.CHANNEL, SetupUiState(botDone = true).firstIncomplete)
        assertEquals(SetupStep.OPENROUTER, atOpenRouter.firstIncomplete)
        assertFalse(atOpenRouter.allDone)
    }

    @Test fun skippingOpenRouterMovesOnToPermissions() {
        val skipped = atOpenRouter.copy(openRouterSkipped = true)
        assertEquals(SetupStep.PERMISSIONS, skipped.firstIncomplete)
        assertFalse(skipped.allDone)
    }

    @Test fun setupIsDoneWithoutAnOpenRouterKey() {
        val done = atOpenRouter.copy(openRouterSkipped = true, permissionsDone = true)
        assertTrue(done.allDone)
        assertNull(done.firstIncomplete)
        // The skip lives only in memory; once permissions are recorded the key is still not required.
        assertTrue(atOpenRouter.copy(permissionsDone = true).allDone)
    }

    @Test fun aSavedKeyStillCountsAsDone() {
        val withKey = atOpenRouter.copy(openRouterDone = true)
        assertEquals(SetupStep.PERMISSIONS, withKey.firstIncomplete)
        assertTrue(withKey.copy(permissionsDone = true).allDone)
    }

    @Test fun requiredStepsStillGateSetup() {
        val noInstagram = SetupUiState(botDone = true, channelDone = true, openRouterDone = true, permissionsDone = true)
        assertFalse(noInstagram.allDone)
        assertEquals(SetupStep.INSTAGRAM, noInstagram.firstIncomplete)
    }

    @Test fun openRouterIsTheOnlyOptionalStep() =
        assertEquals(listOf(SetupStep.OPENROUTER), SetupStep.entries.filter { it.optional })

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
        assertEquals("Not set (needed for Analyze)", stepSummary(SetupStep.OPENROUTER, SetupUiState()))
        assertEquals("Set", stepSummary(SetupStep.OPENROUTER, SetupUiState(openRouterDone = true)))
        assertEquals("OpenRouter API key", SetupStep.OPENROUTER.title)
    }
}
