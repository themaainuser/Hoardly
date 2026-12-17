package com.qualityhoarder.media

import androidx.work.WorkInfo
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YtDlpUpdateLogicTest {
    @Test fun statusNames() {
        assertEquals("DONE", updateStatusName("DONE"))
        assertEquals("ALREADY_UP_TO_DATE", updateStatusName("ALREADY_UP_TO_DATE"))
        assertEquals("ALREADY_UP_TO_DATE", updateStatusName(null))
    }

    @Test fun failureRetriesThenGivesUp() {
        assertEquals(UpdateAction.RETRY, updateFailureAction(0))
        assertEquals(UpdateAction.RETRY, updateFailureAction(2))
        assertEquals(UpdateAction.FAILURE, updateFailureAction(3))
        assertEquals(UpdateAction.FAILURE, updateFailureAction(7))
    }

    @Test fun lastUpdatedText() {
        assertEquals("Never", lastUpdatedText(null))
        assertEquals("Last updated: 5 Jan 2026", lastUpdatedText(1_767_614_400_000L, ZoneOffset.UTC))
    }

    @Test fun uiTextFromWorkStates() {
        assertNull(updateProgressText(emptyList()))
        assertEquals("Updating…", updateProgressText(listOf(WorkInfo.State.ENQUEUED)))
        assertEquals("Updating…", updateProgressText(listOf(WorkInfo.State.RUNNING)))
        assertEquals("Downloader is up to date", updateProgressText(listOf(WorkInfo.State.SUCCEEDED)))
        assertEquals("Couldn't update the downloader", updateProgressText(listOf(WorkInfo.State.FAILED)))
        assertEquals("Couldn't update the downloader", updateProgressText(listOf(WorkInfo.State.CANCELLED)))
    }
}
