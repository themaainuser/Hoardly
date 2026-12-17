package com.qualityhoarder.core

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore(name = "qh_settings")

data class SettingsSnapshot(
    val channelId: Long?,
    val channelTitle: String?,
    val ownerUserId: Long?,
    val botUsername: String?,
    val updateOffset: Long?,
    val commentLimit: Int,
    val totalCostMicros: Long,
    val backupMessageId: Long?,
    val lastBackupAt: Long?,
    val ytDlpUpdatedAt: Long?,
)

class AppSettings(context: Context) : CostLedger {
    private val store = context.applicationContext.settingsStore

    private object K {
        val channelId = longPreferencesKey("channel_id")
        val channelTitle = stringPreferencesKey("channel_title")
        val ownerUserId = longPreferencesKey("owner_user_id")
        val botUsername = stringPreferencesKey("bot_username")
        val updateOffset = longPreferencesKey("update_offset")
        val commentLimit = intPreferencesKey("comment_limit")
        val totalCostMicros = longPreferencesKey("total_cost_micros")
        val backupMessageId = longPreferencesKey("backup_message_id")
        val lastBackupAt = longPreferencesKey("last_backup_at")
        val ytDlpUpdatedAt = longPreferencesKey("ytdlp_updated_at")
        val permissionsStepDone = booleanPreferencesKey("permissions_step_done")
    }

    private fun <T> flowOf(key: Preferences.Key<T>): Flow<T?> = store.data.map { it[key] }
    private suspend fun <T> set(key: Preferences.Key<T>, value: T?) {
        store.edit { if (value == null) it.remove(key) else it[key] = value }
    }

    val channelId: Flow<Long?> = flowOf(K.channelId)
    val channelTitle: Flow<String?> = flowOf(K.channelTitle)
    val ownerUserId: Flow<Long?> = flowOf(K.ownerUserId)
    val botUsername: Flow<String?> = flowOf(K.botUsername)
    val updateOffset: Flow<Long?> = flowOf(K.updateOffset)
    val commentLimit: Flow<Int> = store.data.map { it[K.commentLimit] ?: DEFAULT_COMMENT_LIMIT }
    val totalCostMicros: Flow<Long> = store.data.map { it[K.totalCostMicros] ?: 0L }
    val backupMessageId: Flow<Long?> = flowOf(K.backupMessageId)
    val lastBackupAt: Flow<Long?> = flowOf(K.lastBackupAt)
    val ytDlpUpdatedAt: Flow<Long?> = flowOf(K.ytDlpUpdatedAt)
    /** Setup step 5 was gone through; the permissions themselves may still be denied. */
    val permissionsStepDone: Flow<Boolean> = store.data.map { it[K.permissionsStepDone] ?: false }

    suspend fun setChannelId(v: Long?) = set(K.channelId, v)
    suspend fun setChannelTitle(v: String?) = set(K.channelTitle, v)
    suspend fun setOwnerUserId(v: Long?) = set(K.ownerUserId, v)
    suspend fun setBotUsername(v: String?) = set(K.botUsername, v)
    suspend fun setUpdateOffset(v: Long?) = set(K.updateOffset, v)
    suspend fun setCommentLimit(v: Int) = set(K.commentLimit, v)
    suspend fun setTotalCostMicros(v: Long) = set(K.totalCostMicros, v)
    suspend fun setBackupMessageId(v: Long?) = set(K.backupMessageId, v)
    suspend fun setLastBackupAt(v: Long?) = set(K.lastBackupAt, v)
    suspend fun setYtDlpUpdatedAt(v: Long?) = set(K.ytDlpUpdatedAt, v)
    suspend fun setPermissionsStepDone(v: Boolean) = set(K.permissionsStepDone, v)

    /** Adds to the analysis cost in one atomic DataStore edit, so two jobs finishing together both count. */
    override suspend fun add(micros: Long) {
        if (micros <= 0L) return
        store.edit { it[K.totalCostMicros] = (it[K.totalCostMicros] ?: 0L) + micros }
    }

    suspend fun snapshot(): SettingsSnapshot {
        val p = store.data.first()
        return SettingsSnapshot(
            channelId = p[K.channelId],
            channelTitle = p[K.channelTitle],
            ownerUserId = p[K.ownerUserId],
            botUsername = p[K.botUsername],
            updateOffset = p[K.updateOffset],
            commentLimit = p[K.commentLimit] ?: DEFAULT_COMMENT_LIMIT,
            totalCostMicros = p[K.totalCostMicros] ?: 0L,
            backupMessageId = p[K.backupMessageId],
            lastBackupAt = p[K.lastBackupAt],
            ytDlpUpdatedAt = p[K.ytDlpUpdatedAt],
        )
    }

    private companion object {
        const val DEFAULT_COMMENT_LIMIT = 50
    }
}
