package com.qualityhoarder.backup

import com.qualityhoarder.core.AppSettings
import com.qualityhoarder.data.BotMessageLink
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.telegram.TelegramApi
import com.qualityhoarder.telegram.TelegramException
import java.io.File
import kotlinx.coroutines.flow.first

const val BACKUP_FILE_NAME = "qualityhoarder-backup.json"

data class PinnedBackup(val messageId: Long, val fileId: String)

interface BackupTransport {
    suspend fun send(file: File): Long
    suspend fun replace(messageId: Long, file: File)
    suspend fun pin(messageId: Long)
    /** The pinned message's backup document, or null when the pin is missing or is not the backup. */
    suspend fun pinnedDocument(): PinnedBackup?
    suspend fun download(fileId: String, dest: File)
}

interface BackupState {
    suspend fun messageId(): Long?
    suspend fun setMessageId(id: Long)
    suspend fun setPublishedAt(at: Long)
}

class AppSettingsBackupState(private val settings: AppSettings) : BackupState {
    override suspend fun messageId(): Long? = settings.backupMessageId.first()
    override suspend fun setMessageId(id: Long) = settings.setBackupMessageId(id)
    override suspend fun setPublishedAt(at: Long) = settings.setLastBackupAt(at)
}

class TelegramBackupTransport(
    private val api: TelegramApi,
    private val chatId: Long,
) : BackupTransport {
    override suspend fun send(file: File): Long =
        api.sendDocument(chatId, file, BACKUP_FILE_NAME, replyTo = null, silent = true).messageId

    override suspend fun replace(messageId: Long, file: File) {
        api.editMessageDocument(chatId, messageId, file, BACKUP_FILE_NAME)
    }

    override suspend fun pin(messageId: Long) = api.pinChatMessage(chatId, messageId)

    override suspend fun pinnedDocument(): PinnedBackup? {
        val msg = api.getChat(chatId).pinnedMessage ?: return null
        val doc = msg.document ?: return null
        if (doc.fileName != BACKUP_FILE_NAME) return null
        return PinnedBackup(msg.messageId, doc.fileId)
    }

    override suspend fun download(fileId: String, dest: File) {
        api.downloadFile(fileId, dest, maxBytes = 20L * 1024 * 1024)
    }
}

class BackupManager(
    private val repo: SaveRepository,
    private val transport: BackupTransport,
    private val settings: BackupState,
    private val tmpDir: File,
    private val clock: () -> Long,
) {
    suspend fun publish() {
        // No stored id, e.g. the backup check failed on a new phone: a backup already pinned in the
        // channel is merged in and adopted, so this replaces it with old plus new instead of pinning
        // a new file that leaves the old saves unreachable.
        if (settings.messageId() == null) transport.pinnedDocument()?.let { merge(it) }
        var content = readContent()
        repeat(MAX_PUBLISHES) {
            publishOnce(content)
            // Saves can change while the upload runs, and a queued backup request may have been dropped.
            val after = readContent()
            if (after == content) return
            content = after
        }
    }

    private suspend fun readContent() = repo.all() to repo.allLinks()

    private suspend fun publishOnce(content: Pair<List<SaveRecord>, List<BotMessageLink>>) {
        val now = clock()
        val text = BackupCodec.encode(
            BackupSnapshot(createdAt = now, saves = content.first, links = content.second)
        )
        tmpDir.mkdirs()
        val file = File.createTempFile("backup-", ".json", tmpDir)
        try {
            file.writeText(text)
            val existing = settings.messageId()
            if (existing == null) {
                sendAndPin(file)
            } else {
                val replaced = try {
                    transport.replace(existing, file)
                    true
                } catch (e: TelegramException) {
                    when {
                        e.code == 400 && e.description.contains("message is not modified", ignoreCase = true) -> true
                        e.code == 400 && (e.description.contains("message to edit not found", ignoreCase = true) ||
                            e.description.contains("MESSAGE_ID_INVALID")) -> false
                        else -> throw e
                    }
                }
                if (replaced) {
                    // Every pin posts a service message, so pin only when it is not already pinned.
                    if (transport.pinnedDocument()?.messageId != existing) transport.pin(existing)
                } else {
                    sendAndPin(file)
                }
            }
            settings.setPublishedAt(now)
        } finally {
            file.delete()
        }
    }

    private suspend fun sendAndPin(file: File) {
        val id = transport.send(file)
        // Store first: a failed pin must not make the retry send another document.
        settings.setMessageId(id)
        transport.pin(id)
    }

    /**
     * Replaces every save and link with the pinned backup; the number of saves, or null when there
     * is none. It deletes anything newer on this phone, so it is only for setup's restores (AUTO on
     * an empty phone, or after the owner confirms). Everything else, including the bot controller
     * (Task 13) meeting a tapped save it doesn't know, must use [mergeRestore].
     */
    suspend fun restore(): Int? {
        val pinned = transport.pinnedDocument() ?: return null
        val snap = download(pinned)
        repo.replaceAll(snap.saves, snap.links)
        settings.setMessageId(pinned.messageId)
        return snap.saves.size
    }

    /**
     * Adds the pinned backup's saves and links that this phone doesn't have, and adopts the pinned
     * message. Nothing is replaced or deleted. The number of saves added, or null when nothing is
     * pinned.
     */
    suspend fun mergeRestore(): Int? {
        val pinned = transport.pinnedDocument() ?: return null
        return merge(pinned)
    }

    private suspend fun merge(pinned: PinnedBackup): Int {
        val snap = download(pinned)
        val added = repo.mergeAll(snap.saves, snap.links)
        settings.setMessageId(pinned.messageId)
        return added
    }

    private suspend fun download(pinned: PinnedBackup): BackupSnapshot {
        tmpDir.mkdirs()
        val file = File.createTempFile("restore-", ".json", tmpDir)
        try {
            transport.download(pinned.fileId, file)
            return BackupCodec.decode(file.readText())
        } finally {
            file.delete()
        }
    }

    private companion object {
        const val MAX_PUBLISHES = 3
    }
}
