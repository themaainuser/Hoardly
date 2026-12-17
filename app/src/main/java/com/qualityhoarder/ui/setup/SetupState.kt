package com.qualityhoarder.ui.setup

import com.qualityhoarder.core.AppSettings
import kotlinx.coroutines.flow.first

enum class SetupStep(val title: String) {
    BOT("Telegram bot"),
    CHANNEL("Channel"),
    INSTAGRAM("Instagram login"),
    OPENAI("OpenAI API key"),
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
    val openAiDone: Boolean = false,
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
        SetupStep.OPENAI -> openAiDone
        SetupStep.PERMISSIONS -> permissionsDone
    }

    val allDone: Boolean get() = SetupStep.entries.all(::isDone)
    val firstIncomplete: SetupStep? get() = SetupStep.entries.firstOrNull { !isDone(it) }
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
