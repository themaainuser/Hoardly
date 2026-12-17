package com.qualityhoarder.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityhoarder.ui.home.HomeScreen
import com.qualityhoarder.ui.settings.SettingsScreen
import com.qualityhoarder.ui.setup.SetupScreen
import com.qualityhoarder.ui.setup.SetupStep
import com.qualityhoarder.ui.setup.SetupViewModel

/** Setup until the required steps are done (the OpenRouter key is optional), then Home; Settings is reached from Home's top bar. */
class MainActivity : ComponentActivity() {
    private val setupVm: SetupViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { AppRoot(setupVm) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Picks up permissions changed in system settings, and starts the listener once set up.
        setupVm.refresh()
    }
}

@Composable
private fun AppRoot(setupVm: SetupViewModel) {
    val setup by setupVm.state.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var redo by rememberSaveable { mutableStateOf<String?>(null) }
    val redoStep = redo?.let { name -> SetupStep.entries.firstOrNull { it.name == name } }

    when {
        !setup.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        redoStep != null -> SetupScreen(setupVm, redoStep, onDone = {
            setupVm.onActiveStep(null)
            redo = null
        })
        !setup.allDone -> SetupScreen(setupVm, redoStep = null, onDone = {})
        showSettings -> SettingsScreen(
            setup = setup,
            onBack = { showSettings = false },
            onRedo = { redo = it.name },
        )
        else -> HomeScreen(onOpenSettings = { showSettings = true })
    }
}
