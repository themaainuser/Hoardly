package com.qualityhoarder.analysis

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AnalysisJobStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_797_500_000_000L
    private val dir by lazy { File(tmp.root, "analysis-jobs") }
    private val store by lazy { AnalysisJobStore(dir, clock = { now }) }

    @Test fun aWrittenJobIsReadBackByItsPlaceholderId() {
        val job = AnalysisJob.Refine("save-1", "🔍 " + "text ".repeat(3000), "shorter", 500L)
        store.write(job)
        assertEquals(job, store.read(500L))
        assertNull(store.read(501L))
    }

    @Test fun deleteRemovesIt() {
        store.write(AnalysisJob.Analyze("save-1", null, 500L))
        store.delete(500L)
        assertNull(store.read(500L))
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test fun anUnreadableFileReadsAsNothing() {
        dir.mkdirs()
        File(dir, "500.json").writeText("{broken")
        assertNull(store.read(500L))
    }

    @Test fun aSavedResultIsReadBackWithItsPostingProgress() {
        val result = SavedResult("🔍 <b>What happens</b>\nA cat.", chunksPosted = 1, lastMessageId = 500L)
        store.writeResult(500L, result)
        assertEquals(result, store.readResult(500L))
        assertNull(store.readResult(501L))
        store.writeResult(500L, result.copy(chunksPosted = 2, lastMessageId = 901L))
        assertEquals(2, store.readResult(500L)!!.chunksPosted)
    }

    @Test fun deleteRemovesTheJobAndItsResultButDeleteResultOnlyTheResult() {
        store.write(AnalysisJob.Analyze("save-1", null, 500L))
        store.writeResult(500L, SavedResult("text"))
        store.deleteResult(500L)
        assertNull(store.readResult(500L))
        assertTrue(store.read(500L) != null)
        store.writeResult(500L, SavedResult("text"))
        store.delete(500L)
        assertNull(store.read(500L))
        assertNull(store.readResult(500L))
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test fun anUnreadableResultReadsAsNothing() {
        dir.mkdirs()
        File(dir, "500.result").writeText("{broken")
        assertNull(store.readResult(500L))
    }

    @Test fun theSweepAlsoRemovesOldResults() {
        store.writeResult(1L, SavedResult("old"))
        File(dir, "1.result").setLastModified(now - 8 * 24 * 3600_000L)
        store.write(AnalysisJob.Analyze("new", null, 3L))
        assertFalse(File(dir, "1.result").exists())
    }

    @Test fun writingSweepsFilesOlderThanAWeek() {
        store.write(AnalysisJob.Analyze("old", null, 1L))
        File(dir, "1.json").setLastModified(now - 8 * 24 * 3600_000L)
        store.write(AnalysisJob.Analyze("recent", null, 2L))
        File(dir, "2.json").setLastModified(now - 6 * 24 * 3600_000L)
        store.write(AnalysisJob.Analyze("new", null, 3L))
        assertFalse(File(dir, "1.json").exists())
        assertTrue(File(dir, "2.json").exists())
        assertTrue(File(dir, "3.json").exists())
    }
}
