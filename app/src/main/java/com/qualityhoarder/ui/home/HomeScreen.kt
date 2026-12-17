package com.qualityhoarder.ui.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qualityhoarder.data.SaveRecord

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpenSettings: () -> Unit, vm: HomeViewModel = viewModel()) {
    val saves by vm.saves.collectAsStateWithLifecycle()
    val overrides by vm.sizeOverrides.collectAsStateWithLifecycle()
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
                list.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "Share a reel to QualityHoarder to see it here.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                else -> {
                    val sizes = remember(list, overrides) { resolveSizes(list.map { it.id }, overrides) }
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(8.dp),
                        verticalItemSpacing = 8.dp,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            count = list.size,
                            key = { list[it].id },
                            span = {
                                if (isFullLine(sizes[it])) StaggeredGridItemSpan.FullLine
                                else StaggeredGridItemSpan.SingleLane
                            },
                        ) { index ->
                            val record = list[index]
                            SaveTile(
                                record = record,
                                size = sizes[index],
                                override = overrides[record.id],
                                onSetSize = { vm.setSize(record.id, it) },
                                onTap = {
                                    when (tapAction(record.status)) {
                                        TapAction.RETRY -> {
                                            vm.retry(record)
                                            Toast.makeText(context, "Trying again", Toast.LENGTH_SHORT).show()
                                        }
                                        TapAction.OPEN -> openPost(context, record.url)
                                    }
                                },
                                onOpen = { openPost(context, record.url) },
                                onRetry = {
                                    vm.retry(record)
                                    Toast.makeText(context, "Trying again", Toast.LENGTH_SHORT).show()
                                },
                                onDiscard = { toDiscard = record },
                            )
                        }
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

/** Opens the original post; Android sends instagram.com and youtube.com links to their apps when installed. */
private fun openPost(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show()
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
