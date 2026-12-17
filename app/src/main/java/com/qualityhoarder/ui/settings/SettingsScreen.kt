package com.qualityhoarder.ui.settings

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.qualityhoarder.core.AppSettings
import com.qualityhoarder.media.YtDlpUpdateWorker
import com.qualityhoarder.media.lastUpdatedText
import com.qualityhoarder.media.updateProgressText
import kotlinx.coroutines.flow.map
import com.qualityhoarder.ui.setup.SetupStep
import com.qualityhoarder.ui.setup.SetupUiState
import com.qualityhoarder.ui.setup.stepSummary
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

const val MIN_COMMENT_LIMIT = 10
const val MAX_COMMENT_LIMIT = 200

fun clampCommentLimit(value: Int): Int = value.coerceIn(MIN_COMMENT_LIMIT, MAX_COMMENT_LIMIT)

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = AppSettings(app)

    /** null until read. */
    val commentLimit: StateFlow<Int?> =
        settings.commentLimit.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val totalCostMicros: StateFlow<Long> =
        settings.totalCostMicros.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    /** null until read. */
    val ytDlpUpdatedAt: StateFlow<Long?> =
        settings.ytDlpUpdatedAt.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val updateText: StateFlow<String?> =
        WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(YtDlpUpdateWorker.NOW_NAME)
            .map { infos -> updateProgressText(infos.map(WorkInfo::state)) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun updateDownloader() = YtDlpUpdateWorker.updateNow(getApplication())

    fun setCommentLimit(value: Int) {
        viewModelScope.launch { settings.setCommentLimit(clampCommentLimit(value)) }
    }
}

/** Settings (spec §7.7): redo a setup step, the comment limit and the analysis cost so far. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    setup: SetupUiState,
    onBack: () -> Unit,
    onRedo: (SetupStep) -> Unit,
    vm: SettingsViewModel = viewModel(),
) {
    BackHandler(onBack = onBack)
    val limit by vm.commentLimit.collectAsStateWithLifecycle()
    val costMicros by vm.totalCostMicros.collectAsStateWithLifecycle()
    val updatedAt by vm.ytDlpUpdatedAt.collectAsStateWithLifecycle()
    val updateText by vm.updateText.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Setup", style = MaterialTheme.typography.titleMedium)
            for (step in SetupStep.entries) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(step.title, style = MaterialTheme.typography.bodyLarge)
                        Text(stepSummary(step, setup), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { onRedo(step) }) { Text("Redo") }
                }
            }
            HorizontalDivider()
            limit?.let { CommentLimit(it, vm::setCommentLimit) }
            HorizontalDivider()
            Text("Analysis cost so far", style = MaterialTheme.typography.titleMedium)
            Text("$%.2f".format(costMicros / 1e6), style = MaterialTheme.typography.headlineSmall)
            HorizontalDivider()
            Text("Downloader", style = MaterialTheme.typography.titleMedium)
            Text(lastUpdatedText(updatedAt), style = MaterialTheme.typography.bodySmall)
            updateText?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Button(onClick = vm::updateDownloader, enabled = updateText != "Updating…") { Text("Update downloader") }
        }
    }
}

@Composable
private fun CommentLimit(stored: Int, onSave: (Int) -> Unit) {
    // Local while dragging; stored when the drag ends.
    var value by remember(stored) { mutableStateOf(clampCommentLimit(stored).toFloat()) }
    Text("Comments to collect: ${value.roundToInt()}", style = MaterialTheme.typography.titleMedium)
    Slider(
        value = value,
        onValueChange = { value = it },
        onValueChangeFinished = { onSave(value.roundToInt()) },
        valueRange = MIN_COMMENT_LIMIT.toFloat()..MAX_COMMENT_LIMIT.toFloat(),
        steps = (MAX_COMMENT_LIMIT - MIN_COMMENT_LIMIT) / 10 - 1,
    )
}
