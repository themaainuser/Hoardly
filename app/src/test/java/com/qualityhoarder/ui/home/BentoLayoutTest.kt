package com.qualityhoarder.ui.home

import com.qualityhoarder.data.SaveStatus
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BentoLayoutTest {
    private val ids = List(1000) { UUID.randomUUID().toString() }

    @Test
    fun `same ids give the same sizes`() {
        assertEquals(autoSizes(ids), autoSizes(ids))
        assertEquals(autoSizes(ids.take(10)), autoSizes(ids).take(10))
    }

    @Test
    fun `sizes are spread roughly as designed`() {
        val sizes = autoSizes(ids)
        val large = sizes.count { it == TileSize.LARGE } / 10.0
        val small = sizes.count { it == TileSize.SMALL } / 10.0
        assertTrue("large=$large", large in 8.0..25.0)
        assertTrue("small=$small", small in 35.0..65.0)
    }

    @Test
    fun `never two large in a row`() {
        val sizes = autoSizes(ids)
        for (i in 1 until sizes.size) {
            assertFalse("at $i", sizes[i] == TileSize.LARGE && sizes[i - 1] == TileSize.LARGE)
        }
    }

    @Test
    fun `empty list gives empty sizes`() {
        assertEquals(emptyList<TileSize>(), autoSizes(emptyList()))
    }

    @Test
    fun `aspect values`() {
        assertEquals(1.0f, aspectFor(TileSize.SMALL), 0.0001f)
        assertEquals(0.62f, aspectFor(TileSize.MEDIUM), 0.0001f)
        assertEquals(1.6f, aspectFor(TileSize.LARGE), 0.0001f)
    }

    @Test
    fun `only large spans the full line`() {
        assertTrue(isFullLine(TileSize.LARGE))
        assertFalse(isFullLine(TileSize.SMALL))
        assertFalse(isFullLine(TileSize.MEDIUM))
    }

    @Test
    fun `tap retries failed saves and opens the rest`() {
        for (s in SaveStatus.values()) {
            assertEquals(if (s == SaveStatus.FAILED) TapAction.RETRY else TapAction.OPEN, tapAction(s))
        }
    }
}
