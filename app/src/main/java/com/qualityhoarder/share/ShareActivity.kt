package com.qualityhoarder.share

import android.os.Bundle
import android.content.Intent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.qualityhoarder.core.InstagramSession
import com.qualityhoarder.core.KeystoreSecretStore
import com.qualityhoarder.core.SecretKey
import com.qualityhoarder.data.AppDatabase
import com.qualityhoarder.data.RoomSaveRepository
import com.qualityhoarder.link.LinkResolver
import com.qualityhoarder.link.SourceLink
import com.qualityhoarder.save.SaveScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

class ShareActivity : ComponentActivity() {
    private lateinit var intake: ShareIntake
    private var handled = false

    private sealed interface UiState {
        data object Loading : UiState
        data class Ask(val link: SourceLink, val savedOn: String?) : UiState
    }

    private var state by mutableStateOf<UiState>(UiState.Loading)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = RoomSaveRepository(AppDatabase.get(applicationContext))
        intake = ShareIntake(LinkResolver(buildClient()), repo)
        val text = intent?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT)

        setContent {
            MaterialTheme {
                (state as? UiState.Ask)?.let { ask ->
                    ShareSheet(
                        link = ask.link,
                        savedOn = ask.savedOn,
                        onSave = { note -> saveAndFinish(ask.link, note) },
                        onSkip = { if (ask.savedOn == null) saveAndFinish(ask.link, null) else finish() },
                        onCancel = { finish() },
                    )
                }
            }
        }

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { intake.inspect(text) }
            when (result) {
                Intake.NoUrl -> toastAndFinish("No link found to save")
                is Intake.Failed -> toastAndFinish(result.message)
                is Intake.Ready -> state = UiState.Ask(result.link, null)
                is Intake.AlreadySaved -> {
                    val link = com.qualityhoarder.link.LinkParser.classify(result.record.url)
                    if (link == null) toastAndFinish("No link found to save")
                    else state = UiState.Ask(link, formatSavedOn(result.record.savedAt))
                }
            }
        }
    }

    private fun formatSavedOn(savedAt: Long): String =
        "Saved on " + DateTimeFormatter.ofPattern("d MMM").format(Instant.ofEpochMilli(savedAt).atZone(ZoneId.systemDefault()))

    private fun toastAndFinish(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun saveAndFinish(link: SourceLink, note: String?) {
        if (handled) return
        handled = true
        val appContext = applicationContext
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val saved = intake.save(link, note?.trim()?.ifEmpty { null }, System.currentTimeMillis())
                SaveScheduler.enqueue(appContext, saved.id)
            }
            finish()
        }
    }

    private fun buildClient(): OkHttpClient {
        val session = try {
            KeystoreSecretStore(applicationContext).get(SecretKey.INSTAGRAM_COOKIES)?.let { InstagramSession.fromJson(it) }
        } catch (e: Exception) { null }
        val cookie = session?.cookieHeader()?.takeIf { it.isNotEmpty() }
        return OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val b = req.newBuilder().header("User-Agent", DESKTOP_UA)
            val host = req.url.host
            if (cookie != null && (host == "instagram.com" || host.endsWith(".instagram.com"))) b.header("Cookie", cookie)
            chain.proceed(b.build())
        }.build()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareSheet(link: SourceLink, savedOn: String?, onSave: (String?) -> Unit, onSkip: () -> Unit, onCancel: () -> Unit) {
    var note by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Swipe, tap outside and back all count as Skip; only the X cancels.
    ModalBottomSheet(onDismissRequest = onSkip, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).imePadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Save to QualityHoarder", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text("✕") }
            }
            Text(shorten(link.url), style = MaterialTheme.typography.bodyMedium)
            if (savedOn != null) {
                Spacer(Modifier.height(8.dp))
                Text(savedOn, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("What caught your eye? (optional)") },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                OutlinedButton(onClick = onSkip) { Text("Skip") }
                Button(onClick = { onSave(note) }) { Text(if (savedOn != null) "Save again" else "Save") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun shorten(url: String): String {
    val bare = url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
    return if (bare.length > 34) bare.take(33) + "…" else bare
}
