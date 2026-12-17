package com.qualityhoarder.ui.home

import com.qualityhoarder.data.SaveStatus

enum class TileSize { SMALL, MEDIUM, LARGE }

enum class TapAction { OPEN, RETRY }

/** Width over height: square, tall, wide. */
fun aspectFor(size: TileSize): Float = when (size) {
    TileSize.SMALL -> 1.0f
    TileSize.MEDIUM -> 0.62f
    TileSize.LARGE -> 1.6f
}

/** Only the wide tile takes a whole row. */
fun isFullLine(size: TileSize): Boolean = size == TileSize.LARGE

/** A failed save retries on tap; anything else opens the original post. */
fun tapAction(status: SaveStatus): TapAction =
    if (status == SaveStatus.FAILED) TapAction.RETRY else TapAction.OPEN

/** The size a save id maps to before the no-two-LARGE rule: about 50% SMALL, 35% MEDIUM, 15% LARGE. */
internal fun rawSize(id: String): TileSize {
    val bucket = (id.hashCode() and Int.MAX_VALUE) % 100
    return when {
        bucket < 50 -> TileSize.SMALL
        bucket < 85 -> TileSize.MEDIUM
        else -> TileSize.LARGE
    }
}

/**
 * Sizes for the ordered ids. Stable: depends only on the ids, never on time or random state.
 * A LARGE that would follow a LARGE becomes MEDIUM.
 */
fun autoSizes(ids: List<String>): List<TileSize> {
    var previous: TileSize? = null
    return ids.map { id ->
        var size = rawSize(id)
        if (size == TileSize.LARGE && previous == TileSize.LARGE) size = TileSize.MEDIUM
        previous = size
        size
    }
}

/**
 * Sizes with the owner's choices applied. An override always wins and stays as chosen; an auto tile
 * that would follow a LARGE tile, auto or chosen, becomes MEDIUM. Overrides for unknown ids are ignored.
 */
fun resolveSizes(ids: List<String>, overrides: Map<String, TileSize>): List<TileSize> {
    var previous: TileSize? = null
    return ids.map { id ->
        val chosen = overrides[id]
        var size = chosen ?: rawSize(id)
        if (chosen == null && size == TileSize.LARGE && previous == TileSize.LARGE) size = TileSize.MEDIUM
        previous = size
        size
    }
}
