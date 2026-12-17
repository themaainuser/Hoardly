package com.qualityhoarder.ui.home

import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The small badge over a tile: null once the save is in the channel. */
internal fun badgeText(status: SaveStatus): String? = when (status) {
    SaveStatus.IN_CHANNEL -> null
    SaveStatus.FAILED -> "Failed, tap to retry"
    else -> "Saving…"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SaveTile(
    record: SaveRecord,
    size: TileSize,
    override: TileSize?,
    onSetSize: (TileSize?) -> Unit,
    onTap: () -> Unit,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
) {
    val failed = record.status == SaveStatus.FAILED
    var menuOpen by remember { mutableStateOf(false) }
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .aspectRatio(aspectFor(size))
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClickLabel = if (failed) "Try again" else "Open the original post",
                onLongClickLabel = "More options",
                onLongClick = { menuOpen = true },
                onClick = onTap,
            ),
    ) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        Thumbnail(record.thumbnailPath, widthPx)
        badgeText(record.status)?.let { text ->
            Text(
                text,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(text = { Text("Open") }, onClick = { menuOpen = false; onOpen() })
            if (failed) {
                DropdownMenuItem(text = { Text("Retry") }, onClick = { menuOpen = false; onRetry() })
                DropdownMenuItem(text = { Text("Discard") }, onClick = { menuOpen = false; onDiscard() })
            }
            HorizontalDivider()
            Text("Size", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            listOf<Pair<String, TileSize?>>(
                "Auto" to null, "Small" to TileSize.SMALL, "Medium" to TileSize.MEDIUM, "Large" to TileSize.LARGE,
            ).forEach { (label, choice) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = { RadioButton(selected = override == choice, onClick = null) },
                    onClick = { menuOpen = false; onSetSize(choice) },
                )
            }
        }
    }
}

@Composable
private fun Thumbnail(path: String?, targetWidthPx: Int) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, path, targetWidthPx) {
        value = path?.let {
            withContext(Dispatchers.IO) { runCatching { decodeSampled(it, targetWidthPx) }.getOrNull() }
        }
    }
    val image = bitmap
    if (image != null) {
        Image(bitmap = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    } else {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

/** Decodes at the largest power-of-two reduction that still has at least [targetWidthPx] pixels across. */
private fun decodeSampled(path: String, targetWidthPx: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    if (bounds.outWidth > 0 && targetWidthPx > 0) {
        while (bounds.outWidth / (sample * 2) >= targetWidthPx) sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(path, options)?.asImageBitmap()
}
