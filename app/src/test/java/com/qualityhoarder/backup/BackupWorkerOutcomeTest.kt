package com.qualityhoarder.backup

import com.qualityhoarder.telegram.TelegramException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupWorkerOutcomeTest {
    private fun tg(code: Int) = TelegramException(code, "x", null)

    @Test fun transientErrorsRetry() {
        assertEquals(BackupOutcome.RETRY, backupOutcomeFor(tg(429)))
        assertEquals(BackupOutcome.RETRY, backupOutcomeFor(tg(502)))
        assertEquals(BackupOutcome.RETRY, backupOutcomeFor(IOException("net")))
    }

    @Test fun permanentErrorsFail() {
        for (c in listOf(400, 401, 403, 404)) assertEquals(BackupOutcome.FAILURE, backupOutcomeFor(tg(c)))
    }
}
