package com.qualityhoarder.ui.home

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The owner's tile size choices, kept in private preferences. Cosmetic: not in Room, not in the backup. */
class TileSizeStore(context: Context) {
    private val appContext = context.applicationContext

    // The first access reads the file from disk, so only call load() and set() off the main thread.
    private val prefs by lazy { appContext.getSharedPreferences(NAME, Context.MODE_PRIVATE) }
    private val _sizes = MutableStateFlow<Map<String, TileSize>>(emptyMap())
    val sizes: StateFlow<Map<String, TileSize>> = _sizes.asStateFlow()

    /** Reads the saved choices. Blocking disk work: call from Dispatchers.IO. */
    fun load() {
        _sizes.value = read()
    }

    /** Null means Auto: the override is removed. Blocking disk work: call from Dispatchers.IO. */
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
