package com.qualityhoarder.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Test

class RestoreDecisionTest {
    @Test fun emptyPhoneWithABackupRestoresAutomatically() =
        assertEquals(RestoreDecision.AUTO, restoreDecision(localCount = 0, hasBackup = true))

    @Test fun phoneWithSavesIsOnlyOfferedTheBackup() {
        assertEquals(RestoreDecision.OFFER, restoreDecision(localCount = 1, hasBackup = true))
        assertEquals(RestoreDecision.OFFER, restoreDecision(localCount = 250, hasBackup = true))
    }

    @Test fun noBackupMeansNothingToDo() {
        assertEquals(RestoreDecision.NONE, restoreDecision(localCount = 0, hasBackup = false))
        assertEquals(RestoreDecision.NONE, restoreDecision(localCount = 3, hasBackup = false))
    }
}
