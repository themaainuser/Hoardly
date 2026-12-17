package com.qualityhoarder.backup

import com.qualityhoarder.testing.link
import com.qualityhoarder.testing.record
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BackupCodecTest {
    @Test fun roundTrip() {
        val s = BackupSnapshot(createdAt = 1, saves = listOf(record()), links = listOf(link()))
        assertEquals(s, BackupCodec.decode(BackupCodec.encode(s)))
    }

    @Test fun ignoresUnknownKeys() {
        val json = """{"version":1,"createdAt":5,"saves":[],"links":[],"future":"x"}"""
        assertEquals(5L, BackupCodec.decode(json).createdAt)
    }

    @Test fun writesDefaults() {
        assertEquals(true, BackupCodec.encode(BackupSnapshot(createdAt = 1, saves = emptyList(), links = emptyList()))
            .contains("\"version\""))
    }

    @Test fun holdsNoSecretFields() {
        val text = BackupCodec.encode(BackupSnapshot(createdAt = 1, saves = listOf(record()), links = listOf(link())))
        assertFalse(text.contains("token", ignoreCase = true))
        assertFalse(text.contains("cookie", ignoreCase = true))
    }
}
