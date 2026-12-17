package com.qualityhoarder.save

import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.data.SaveStatus

/** A manual Retry: the failed notification's action or a tap on Home. */
object ManualRetry {
    /**
     * A failed save starts over: queued, with no error and its attempts reset to 0, so it gets the
     * full retry cap again. A save still in progress is left as it is. Returns whether to enqueue
     * [saveId] (enqueueing keeps an already queued run); false when it is saved or gone.
     */
    suspend fun prepare(repo: SaveRepository, saveId: String): Boolean {
        val rec = repo.get(saveId) ?: return false
        if (rec.status == SaveStatus.IN_CHANNEL) return false
        if (rec.status == SaveStatus.FAILED) {
            repo.update(rec.copy(status = SaveStatus.QUEUED, attempts = 0, error = null))
        }
        return true
    }
}

/**
 * The saves to enqueue again at app start: every one not in the channel and not failed. That
 * covers a process that died between creating a save and enqueueing it, and restored rows that
 * were in progress on the old phone. Enqueueing keeps work that is already queued.
 */
fun savesToResume(records: List<SaveRecord>): List<String> =
    records.filter { it.status != SaveStatus.IN_CHANNEL && it.status != SaveStatus.FAILED }.map { it.id }
