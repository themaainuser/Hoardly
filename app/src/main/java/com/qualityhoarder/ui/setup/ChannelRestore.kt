package com.qualityhoarder.ui.setup

import android.content.Context
import com.qualityhoarder.backup.AppSettingsBackupState
import com.qualityhoarder.backup.BackupManager
import com.qualityhoarder.backup.TelegramBackupTransport
import com.qualityhoarder.core.AppSettings
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.telegram.TelegramApi
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The linked channel's pinned backup (spec §7.9). An empty phone restores at once; a phone with
 * saves is only offered it, since a restore replaces them all ([restoreDecision]).
 */
class ChannelRestore(
    private val context: Context,
    private val settings: AppSettings,
    private val repo: SaveRepository,
) {
    /** [notice] to show, and [offer] (the phone's save count) when restoring is only offered. */
    data class AfterLink(val notice: String?, val offer: Int?)

    suspend fun afterLink(api: TelegramApi, chatId: Long): AfterLink = withContext(Dispatchers.IO) {
        try {
            val hasBackup = TelegramBackupTransport(api, chatId).pinnedDocument() != null
            val localCount = repo.all().size
            when (restoreDecision(localCount, hasBackup)) {
                RestoreDecision.AUTO -> AfterLink(manager(api, chatId).restore()?.let(::restoredNotice), null)
                RestoreDecision.OFFER -> AfterLink(null, localCount)
                RestoreDecision.NONE -> AfterLink(null, null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AfterLink(MSG_FAILED, null)
        }
    }

    /** The owner confirmed the offer: replaces this phone's saves. Returns the notice. */
    suspend fun restoreConfirmed(api: TelegramApi, chatId: Long): String = withContext(Dispatchers.IO) {
        try {
            manager(api, chatId).restore()?.let(::restoredNotice) ?: "Couldn't find the backup in your channel"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MSG_FAILED
        }
    }

    private fun manager(api: TelegramApi, chatId: Long) = BackupManager(
        repo = repo,
        transport = TelegramBackupTransport(api, chatId),
        settings = AppSettingsBackupState(settings),
        tmpDir = File(context.cacheDir, "backup"),
        clock = System::currentTimeMillis,
    )

    private fun restoredNotice(count: Int) = "Restored $count saves from your channel"

    companion object {
        const val MSG_FAILED = "Couldn't check your channel for a backup"
    }
}
