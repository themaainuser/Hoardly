package com.qualityhoarder.ui.home

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The owner's tile size choices, kept in private preferences. Cosmetic: not in Room, not in the backup. */
class TileSizeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    private val _sizes = MutableStateFlow(read())
    val sizes: StateFlow<Map<String, TileSize>> = _sizes.asStateFlow()

    /** Null means Auto: the override is removed. */
    fun set(id: String, size: TileSize?) {
        prefs.edit().apply { if (size == null) remove(id) else putString(id, size.name) }.apply()
        _sizes.value = read()
    }

    private fun read(): Map<String, TileSize> =
        prefs.all.mapNotNull { (id, v) ->
            (v as? String)?.let { name -> TileSize.values().firstOrNull { it.name == name } }?.let { id to it }
        }.toMap()

    private companion object {
        const val NAME = "qh_tile_sizes"
    }
}
