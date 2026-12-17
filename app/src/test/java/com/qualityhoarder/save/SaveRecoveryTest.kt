package com.qualityhoarder.save

import com.qualityhoarder.data.FakeSaveRepository
import com.qualityhoarder.data.SaveStatus
import com.qualityhoarder.testing.record
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveRecoveryTest {
    private val repo = FakeSaveRepository()

    // ---- F10: manual retry ----

    @Test fun manualRetryOfAFailedSaveResetsAttemptsAndError() = runTest {
        val failed = record(id = "f", status = SaveStatus.FAILED, attempts = 5, error = "Download failed")
        repo.replaceAll(listOf(failed), emptyList())
        assertTrue(ManualRetry.prepare(repo, "f"))
        assertEquals(failed.copy(status = SaveStatus.QUEUED, attempts = 0, error = null), repo.get("f"))
    }

    @Test fun manualRetryLeavesASaveInProgressAloneButStillEnqueuesIt() = runTest {
        val running = record(id = "r", status = SaveStatus.UPLOADING, attempts = 3, error = "Network problem, will retry")
        repo.replaceAll(listOf(running), emptyList())
        assertTrue(ManualRetry.prepare(repo, "r"))
        assertEquals(running, repo.get("r"))
    }

    @Test fun manualRetryDoesNothingForASavedOrMissingSave() = runTest {
        val done = record(id = "d", status = SaveStatus.IN_CHANNEL, attempts = 2)
        repo.replaceAll(listOf(done), emptyList())
        assertFalse(ManualRetry.prepare(repo, "d"))
        assertEquals(done, repo.get("d"))
        assertFalse(ManualRetry.prepare(repo, "missing"))
    }

    // ---- F11: saves to re-enqueue at app start ----

    @Test fun everySaveThatIsNeitherInTheChannelNorFailedIsResumed() {
        val records = SaveStatus.entries.map { record(id = it.name, status = it) }
        assertEquals(
            listOf("QUEUED", "DOWNLOADING", "COLLECTING", "UPLOADING"),
            savesToResume(records),
        )
    }

    @Test fun nothingToResumeWhenAllAreFinished() {
        assertTrue(savesToResume(emptyList()).isEmpty())
        assertTrue(
            savesToResume(listOf(record(id = "a", status = SaveStatus.IN_CHANNEL), record(id = "b", status = SaveStatus.FAILED)))
                .isEmpty(),
        )
    }
}
