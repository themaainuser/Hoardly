package com.qualityhoarder.ui.home

import android.app.Application
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.qualityhoarder.backup.BackupScheduler
import com.qualityhoarder.bot.ListenerControl
import com.qualityhoarder.data.AppDatabase
import com.qualityhoarder.data.RoomSaveRepository
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveStatus
import com.qualityhoarder.notify.Notifications
import com.qualityhoarder.save.ManualRetry
import com.qualityhoarder.save.SaveScheduler
import com.qualityhoarder.save.SaveWorker
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The status shown for a save on Home (spec §7.7). */
fun statusLabel(status: SaveStatus): String = when (status) {
    SaveStatus.QUEUED -> "Queued"
    SaveStatus.DOWNLOADING -> "Downloading"
    SaveStatus.COLLECTING -> "Collecting comments"
    SaveStatus.UPLOADING -> "Uploading"
    SaveStatus.IN_CHANNEL -> "In channel"
    SaveStatus.FAILED -> "Failed"
}

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = RoomSaveRepository(AppDatabase.get(app))

    /** Newest first; null until the first read. */
    val saves: StateFlow<List<SaveRecord>?> =
        repo.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val tileSizes = TileSizeStore(app)

    /** The owner's size choices by save id. */
    val sizeOverrides: StateFlow<Map<String, TileSize>> = tileSizes.sizes

    /** Null resets the tile to Auto. */
    fun setSize(id: String, size: TileSize?) {
        viewModelScope.launch(Dispatchers.IO) { tileSizes.set(id, size) }
    }

    init {
        viewModelScope.launch(Dispatchers.IO) { tileSizes.load() }
    }

    val listenerRunning: StateFlow<Boolean> = ListenerControl.running

    fun startListener() = ListenerControl.start(getApplication())

    /** A manual retry: the attempts start over ([ManualRetry]), then the save is queued again. */
    fun retry(record: SaveRecord) {
        if (record.status != SaveStatus.FAILED) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            withContext(NonCancellable + Dispatchers.IO) {
                if (ManualRetry.prepare(repo, record.id)) SaveScheduler.enqueue(app, record.id)
            }
        }
    }

    /** Deletes a failed save's temp files, thumbnail and record. Finishes even if the screen closes. */
    fun discard(record: SaveRecord) {
        if (record.status != SaveStatus.FAILED) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            withContext(NonCancellable + Dispatchers.IO) {
                WorkManager.getInstance(app).cancelUniqueWork(SaveScheduler.workName(record.id))
                SaveWorker.workDir(app, record.id).deleteRecursively()
                record.thumbnailPath?.let { File(it).delete() }
                repo.delete(record.id)
                tileSizes.set(record.id, null)
                NotificationManagerCompat.from(app).cancel(Notifications.resultId(record.id))
                // The pinned backup still lists it until it is published again.
                BackupScheduler.schedule(app)
            }
        }
    }
}
