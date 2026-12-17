package com.qualityhoarder.save

import com.qualityhoarder.testing.record
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveDocumentTest {
    @Test fun documentHasSpecKeys() {
        val json = SaveDocumentJson.encode(record(note = null).toDocument(ZoneOffset.UTC))
        listOf("\"schema\": \"qualityhoarder.save/v1\"", "\"kind\": \"video\"", "\"my_note\": null",
            "\"comments_status\"", "\"source\"", "\"shortcode\"", "\"duration_sec\"").forEach { assertTrue(it, json.contains(it)) }
    }

    @Test fun documentRoundTrips() {
        val d = record().toDocument(ZoneOffset.UTC)
        assertEquals(d, SaveDocumentJson.decode(SaveDocumentJson.encode(d)))
    }

    @Test fun timesAndValues() {
        val d = record(savedAt = 1_797_484_320_000L).toDocument(ZoneOffset.ofHoursMinutes(5, 30))
        assertEquals("2026-12-17T10:42:00+05:30", d.savedAt)
        assertEquals("2026-12-10T18:03:00Z", d.source.postedAt)
        assertEquals("instagram", d.source.platform)
        assertEquals("ok", d.commentsStatus)
        assertEquals(1, d.comments.size)
        assertEquals("a_user", d.comments[0].username)
        assertEquals(1080, d.video?.width)
        assertEquals(8_123_456L, d.video?.sizeBytes)
    }

    @Test fun nullsAndNoVideo() {
        val d = record(commentsJson = null, commentsStatus = null, noVideo = true, postedAt = null)
            .toDocument(ZoneOffset.UTC)
        assertEquals("unavailable", d.commentsStatus)
        assertTrue(d.comments.isEmpty())
        assertNull(d.video)
        assertNull(d.source.postedAt)
        val json = SaveDocumentJson.encode(d)
        assertTrue(json, json.contains("\"video\": null"))
        assertTrue(json, json.contains("\"view_count\": null"))
        assertTrue(json, json.contains("\"like_count\": 12034"))
    }
}
