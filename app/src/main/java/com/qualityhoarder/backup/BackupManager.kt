package com.qualityhoarder.backup

import com.qualityhoarder.core.AppSettings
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
        val now = clock()
        val text = BackupCodec.encode(
            BackupSnapshot(createdAt = now, saves = repo.all(), links = repo.allLinks())
        )
        tmpDir.mkdirs()
        val file = File.createTempFile("backup-", ".json", tmpDir)
        try {
            file.writeText(text)
            val existing = settings.messageId()
            if (existing == null) {
                sendAndPin(file)
            } else {
                try {
                    transport.replace(existing, file)
                } catch (e: TelegramException) {
                    when {
                        e.code == 400 && e.description.contains("message is not modified", ignoreCase = true) -> Unit
                        e.code == 400 && (e.description.contains("message to edit not found", ignoreCase = true) ||
                            e.description.contains("MESSAGE_ID_INVALID")) -> sendAndPin(file)
                        else -> throw e
                    }
                }
            }
            settings.setPublishedAt(now)
        } finally {
            file.delete()
        }
    }

    private suspend fun sendAndPin(file: File) {
        val id = transport.send(file)
        transport.pin(id)
        settings.setMessageId(id)
    }

    /** Restores from the pinned backup; the number of saves, or null when there is none. */
    suspend fun restore(): Int? {
        val pinned = transport.pinnedDocument() ?: return null
        tmpDir.mkdirs()
        val file = File.createTempFile("restore-", ".json", tmpDir)
        try {
            transport.download(pinned.fileId, file)
            val snap = BackupCodec.decode(file.readText())
            repo.replaceAll(snap.saves, snap.links)
            settings.setMessageId(pinned.messageId)
            return snap.saves.size
        } finally {
            file.delete()
        }
    }
}
