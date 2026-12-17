package com.qualityhoarder.ui.setup

import com.qualityhoarder.core.AppSettings
import kotlinx.coroutines.flow.first

enum class SetupStep(val title: String, val optional: Boolean = false) {
    BOT("Telegram bot"),
    CHANNEL("Channel"),
    INSTAGRAM("Instagram login"),
    // Only Analyze (Task 13) needs it, so setup can finish without it.
    OPENROUTER("OpenRouter API key", optional = true),
    PERMISSIONS("Permissions"),
}

enum class ChannelPhase { IDLE, WAITING, RETRYING, RESTORING, CONFLICT }

data class SetupUiState(
    val loaded: Boolean = false,
    val botUsername: String? = null,
    val botDone: Boolean = false,
    val channelTitle: String? = null,
    val channelDone: Boolean = false,
    val instagramDone: Boolean = false,
    val instagramUsername: String? = null,
    val openRouterDone: Boolean = false,
    /** "Skip for now" was tapped on the OpenRouter step; kept in memory only. */
    val openRouterSkipped: Boolean = false,
    val permissionsDone: Boolean = false,
    val notificationsAllowed: Boolean = false,
    val batteryUnrestricted: Boolean = false,
    /** A token or key check is in flight. */
    val checking: Boolean = false,
    val botError: String? = null,
    val keyError: String? = null,
    val channelPhase: ChannelPhase = ChannelPhase.IDLE,
    /** E.g. "Restored 12 saves from your channel". */
    val notice: String? = null,
    /** The channel has a backup but the phone has this many saves: restoring is offered, not done. */
    val restoreOffer: Int? = null,
) {
    fun isDone(step: SetupStep): Boolean = when (step) {
        SetupStep.BOT -> botDone
        SetupStep.CHANNEL -> channelDone
        SetupStep.INSTAGRAM -> instagramDone
        SetupStep.OPENROUTER -> openRouterDone
        SetupStep.PERMISSIONS -> permissionsDone
    }

    fun isSkipped(step: SetupStep): Boolean = step == SetupStep.OPENROUTER && openRouterSkipped && !openRouterDone

    /** Every required step is done; an optional step (the OpenRouter key) is not needed. */
    val allDone: Boolean get() = SetupStep.entries.filterNot { it.optional }.all(::isDone)

    /** The linked channel's backup check failed: setup offers "Check again", with no new admin event. */
    val canCheckChannelAgain: Boolean
        get() = channelDone && channelPhase == ChannelPhase.IDLE && notice == ChannelRestore.MSG_FAILED

    /** The step the walk-through shows: the first one neither done nor skipped. */
    val firstIncomplete: SetupStep? get() = SetupStep.entries.firstOrNull { !isDone(it) && !isSkipped(it) }
}

/** Stores the linked channel; a different channel's backup pointer is cleared. */
class AppSettingsChannelLinkStore(private val settings: AppSettings) : ChannelLinkStore {
    override suspend fun offset(): Long? = settings.updateOffset.first()
    override suspend fun saveOffset(offset: Long) = settings.setUpdateOffset(offset)

    override suspend fun saveChannel(chatId: Long, title: String?, ownerUserId: Long) {
        if (settings.channelId.first() != chatId) {
            // The stored backup message id belongs to the old channel.
            settings.setBackupMessageId(null)
            settings.setLastBackupAt(null)
        }
        settings.setChannelTitle(title)
        settings.setOwnerUserId(ownerUserId)
        settings.setChannelId(chatId)
    }
}

enum class RestoreDecision { AUTO, OFFER, NONE }

/**
 * Pure: what to do with the linked channel's pinned backup. An empty phone (first run, new phone)
 * restores at once; a phone with saves is only offered it, because a restore replaces them all.
 */
fun restoreDecision(localCount: Int, hasBackup: Boolean): RestoreDecision = when {
    !hasBackup -> RestoreDecision.NONE
    localCount == 0 -> RestoreDecision.AUTO
    else -> RestoreDecision.OFFER
}
