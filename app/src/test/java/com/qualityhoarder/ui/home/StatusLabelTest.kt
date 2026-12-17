package com.qualityhoarder.ui.home

import com.qualityhoarder.data.SaveStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusLabelTest {
    @Test fun everyStatusHasALabel() = assertEquals(
        listOf("Queued", "Downloading", "Collecting comments", "Uploading", "In channel", "Failed"),
        SaveStatus.entries.map { statusLabel(it) },
    )
}
