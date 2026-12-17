package com.qualityhoarder.ui.home

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResolveSizesTest {
    private val ids = List(300) { UUID.randomUUID().toString() }

    @Test
    fun `no overrides matches auto sizes`() {
        assertEquals(autoSizes(ids), resolveSizes(ids, emptyMap()))
    }

    @Test
    fun `an override wins over auto`() {
        val auto = autoSizes(ids)
        val target = ids[5]
        val other = TileSize.values().first { it != auto[5] && it != TileSize.LARGE }
        assertEquals(other, resolveSizes(ids, mapOf(target to other))[5])
    }

    @Test
    fun `removing the override brings back auto`() {
        val withOverride = mapOf(ids[3] to TileSize.LARGE)
        val without = withOverride - ids[3]
        assertEquals(autoSizes(ids), resolveSizes(ids, without))
    }

    @Test
    fun `overrides for unknown ids are ignored`() {
        assertEquals(autoSizes(ids), resolveSizes(ids, mapOf("gone" to TileSize.LARGE)))
    }

    @Test
    fun `an override large next to an auto large keeps the override and demotes the auto`() {
        val raw = ids.map { rawSize(it) }
        val i = (1 until ids.size).first { raw[it] == TileSize.LARGE && raw[it - 1] != TileSize.LARGE }
        val overrides = mapOf(ids[i - 1] to TileSize.LARGE)
        val sizes = resolveSizes(ids, overrides)
        assertEquals(TileSize.LARGE, sizes[i - 1])
        assertEquals(TileSize.MEDIUM, sizes[i])
    }

    @Test
    fun `two override larges in a row both stay large`() {
        val sizes = resolveSizes(ids, mapOf(ids[0] to TileSize.LARGE, ids[1] to TileSize.LARGE))
        assertEquals(TileSize.LARGE, sizes[0])
        assertEquals(TileSize.LARGE, sizes[1])
    }

    @Test
    fun `auto tiles never follow a large`() {
        val sizes = resolveSizes(ids, mapOf(ids[10] to TileSize.LARGE))
        assertEquals(TileSize.LARGE, sizes[10])
        for (i in 1 until sizes.size) {
            if (ids[i] != ids[10]) {
                assertFalse("at $i", sizes[i] == TileSize.LARGE && sizes[i - 1] == TileSize.LARGE)
            }
        }
    }
}
