package com.qualityhoarder.ui.setup

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Setup (spec §7.1). With [redoStep] null it walks through the first incomplete step; with a
 * step from Settings it shows only that one, and [onDone] returns to Settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(vm: SetupViewModel, redoStep: SetupStep?, onDone: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val active = redoStep ?: state.firstIncomplete
    LaunchedEffect(active) { vm.onActiveStep(active) }
    if (redoStep != null) BackHandler(onBack = onDone)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (redoStep == null) "Set up QualityHoarder" else "Redo: ${redoStep.title}") },
                actions = { if (redoStep != null) TextButton(onClick = onDone) { Text("Done") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
            if (redoStep == null || redoStep == SetupStep.CHANNEL) {
                if (state.canCheckChannelAgain) OutlinedButton(onClick = vm::checkChannelAgain) { Text("Check again") }
                // The channel card shows this itself while it is open.
                if (state.channelPhase == ChannelPhase.RESTORING && active != SetupStep.CHANNEL) {
                    Busy("Looking for a backup in your channel…")
                }
                state.restoreOffer?.let { count -> RestoreOffer(count, onConfirm = vm::confirmRestore) }
            }
            for (step in SetupStep.entries) {
                if (redoStep != null && step != redoStep) continue
                StepCard(step, state, expanded = step == active) {
                    when (step) {
                        SetupStep.BOT -> BotStep(state, vm)
                        SetupStep.CHANNEL -> ChannelStep(state, vm)
                        SetupStep.INSTAGRAM -> InstagramStep(state, vm)
                        SetupStep.OPENAI -> OpenAiStep(state, vm, canSkip = redoStep == null)
                        SetupStep.PERMISSIONS -> PermissionsStep(state, vm)
                    }
                }
            }
        }
    }
}

/** One line saying how a finished step is set up. */
fun stepSummary(step: SetupStep, state: SetupUiState): String = when (step) {
    SetupStep.BOT -> state.botUsername?.let { "@$it" } ?: "Not set up"
    SetupStep.CHANNEL -> if (state.channelDone) "Connected to ${state.channelTitle ?: "your channel"}" else "Not connected"
    SetupStep.INSTAGRAM -> when {
        !state.instagramDone -> "Not logged in"
        state.instagramUsername != null -> "Logged in as @${state.instagramUsername}"
        else -> "Logged in"
    }
    SetupStep.OPENAI -> if (state.openAiDone) "Key saved" else "Not set (needed for Analyze)"
    SetupStep.PERMISSIONS -> if (state.permissionsDone) "Done" else "Not done yet"
}

/** The channel has a backup but the phone has saves: restoring replaces them, so it's confirmed first. */
@Composable
private fun RestoreOffer(localCount: Int, onConfirm: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    Text("Your channel has a QualityHoarder backup.", style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = { confirming = true }) { Text("Restore from channel backup") }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Restore from channel backup?") },
            text = { Text("This replaces the $localCount saves on this phone with the channel's backup.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onConfirm()
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StepCard(step: SetupStep, state: SetupUiState, expanded: Boolean, content: @Composable () -> Unit) {
    val done = state.isDone(step)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${step.ordinal + 1}. ${step.title}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (done) Text("✓", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            if (done || state.isSkipped(step)) Text(stepSummary(step, state), style = MaterialTheme.typography.bodyMedium)
            if (expanded) content()
        }
    }
}

@Composable
private fun BotStep(state: SetupUiState, vm: SetupViewModel) {
    val context = LocalContext.current
    // Not saveable: the token must not end up in the saved instance state.
    var token by remember { mutableStateOf("") }
    Text("In Telegram, create a bot with @BotFather and paste the token it gives you.")
    OutlinedButton(onClick = { openUrl(context, "https://t.me/BotFather") }) { Text("Open @BotFather") }
    SecretField(token, { token = it }, "Bot token")
    state.botError?.let { ErrorText(it) }
    Button(onClick = { vm.submitToken(token) }, enabled = !state.checking && token.isNotBlank()) {
        Text(if (state.checking) "Checking…" else "Check token")
    }
}

@Composable
private fun ChannelStep(state: SetupUiState, vm: SetupViewModel) {
    val context = LocalContext.current
    val bot = state.botUsername?.let { "@$it" } ?: "your bot"
    Text(
        buildAnnotatedString {
            append("Create a private channel (any name, e.g. \"Reel Vault\"), then add $bot as an admin with ")
            bold("Post")
            append(", ")
            bold("Edit")
            append(" and ")
            bold("Delete messages")
            append(".")
        },
    )
    OutlinedButton(
        onClick = { openUrl(context, "https://t.me/${state.botUsername}") },
        enabled = state.botUsername != null,
    ) { Text("Open $bot") }
    when (state.channelPhase) {
        ChannelPhase.WAITING -> Busy("Waiting for $bot to become a channel admin…")
        ChannelPhase.RETRYING -> Busy("Can't reach Telegram. Retrying…")
        ChannelPhase.RESTORING -> Busy("Looking for a backup in your channel…")
        ChannelPhase.CONFLICT -> {
            ErrorText("Another app is using this bot")
            OutlinedButton(onClick = vm::retryChannel) { Text("Try again") }
        }
        ChannelPhase.IDLE -> Unit
    }
}

@Composable
private fun InstagramStep(state: SetupUiState, vm: SetupViewModel) {
    val context = LocalContext.current
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.onInstagramLogin(it.resultCode == Activity.RESULT_OK)
    }
    Text("Log in to Instagram so QualityHoarder can collect comments. A spare account is safer than your main one.")
    Button(onClick = { login.launch(Intent(context, InstagramLoginActivity::class.java)) }) {
        Text(if (state.instagramDone) "Log in again" else "Log in to Instagram")
    }
}

@Composable
private fun OpenAiStep(state: SetupUiState, vm: SetupViewModel, canSkip: Boolean) {
    var key by remember { mutableStateOf("") }
    Text("Paste your OpenAI API key. It's checked with a free call that lists models. Only Analyze needs it, so you can add it later in Settings.")
    SecretField(key, { key = it }, "OpenAI API key")
    state.keyError?.let { ErrorText(it) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { vm.submitOpenAiKey(key) }, enabled = !state.checking && key.isNotBlank()) {
            Text(if (state.checking) "Checking…" else "Check key")
        }
        if (canSkip) OutlinedButton(onClick = vm::skipOpenAi, enabled = !state.checking) { Text("Skip for now") }
    }
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun ErrorText(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun androidx.compose.ui.text.AnnotatedString.Builder.bold(text: String) =
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text) }

internal fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app can open $url", Toast.LENGTH_SHORT).show()
    }
}
