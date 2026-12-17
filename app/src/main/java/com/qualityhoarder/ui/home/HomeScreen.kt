package com.qualityhoarder.ui.home

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.data.SaveStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpenSettings: () -> Unit, vm: HomeViewModel = viewModel()) {
    val saves by vm.saves.collectAsStateWithLifecycle()
    val running by vm.listenerRunning.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var toDiscard by remember { mutableStateOf<SaveRecord?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("QualityHoarder") },
                actions = { TextButton(onClick = onOpenSettings) { Text("Settings") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ListenerRow(running = running, onStart = vm::startListener)
            HorizontalDivider()
            val list = saves
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                list.isEmpty() -> Text(
                    "Nothing saved yet. Share a reel to QualityHoarder to save it.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.id }) { record ->
                        SaveRow(
                            record = record,
                            onClick = {
                                if (record.status == SaveStatus.FAILED) {
                                    vm.retry(record)
                                    Toast.makeText(context, "Trying again", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onLongClick = { if (record.status == SaveStatus.FAILED) toDiscard = record },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    toDiscard?.let { record ->
        AlertDialog(
            onDismissRequest = { toDiscard = null },
            title = { Text("Discard this save?") },
            text = { Text("Its downloaded files and its entry here are deleted. Nothing in your channel changes.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.discard(record)
                    toDiscard = null
                }) { Text("Discard") }
            },
            dismissButton = { TextButton(onClick = { toDiscard = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ListenerRow(running: Boolean, onStart: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Telegram listener", style = MaterialTheme.typography.titleSmall)
            Text(
                if (running) "Running" else "Stopped",
                style = MaterialTheme.typography.bodyMedium,
                color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
        if (!running) Button(onClick = onStart) { Text("Start") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SaveRow(record: SaveRecord, onClick: () -> Unit, onLongClick: () -> Unit) {
    val failed = record.status == SaveStatus.FAILED
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = if (failed) "Try again" else null,
                onLongClickLabel = if (failed) "Discard" else null,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Thumbnail(record.thumbnailPath)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                record.uploader?.let { "@$it" } ?: shortUrl(record.url),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(formatDate(record.savedAt), style = MaterialTheme.typography.bodySmall)
            Text(
                statusLabel(record.status),
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            if (failed && record.error != null) {
                Text(
                    "${record.error} · Tap to try again",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Thumbnail(path: String?) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, path) {
        value = path?.let {
            withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(it)?.asImageBitmap() }.getOrNull() }
        }
    }
    val shape = RoundedCornerShape(6.dp)
    val modifier = Modifier.size(width = 48.dp, height = 64.dp).clip(shape)
    val image = bitmap
    if (image != null) {
        Image(bitmap = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy")

private fun formatDate(epochMs: Long): String =
    dateFormat.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

private fun shortUrl(url: String): String =
    url.removePrefix("https://").removePrefix("http://").removePrefix("www.").let {
        if (it.length > 40) it.take(39) + "…" else it
    }
