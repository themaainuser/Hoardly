package com.qualityhoarder.ui.setup

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

/** Step 5: notifications, the battery exemption, then the maker-specific screen where needed. */
@Composable
internal fun PermissionsStep(state: SetupUiState, vm: SetupViewModel) {
    val context = LocalContext.current
    var showMakerScreen by rememberSaveable { mutableStateOf(false) }
    // A denial just leaves the row as it was; nothing here throws on "Don't allow".
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refresh() }
    val battery = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.refresh() }

    if (showMakerScreen) {
        MakerBackgroundHelp(onDone = vm::completePermissions)
        return
    }
    Text("QualityHoarder answers your Analyze taps from the background, so it needs these:")
    PermissionRow(
        label = "Notifications",
        granted = state.notificationsAllowed,
        onAllow = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
    )
    PermissionRow(
        label = "No battery limits",
        granted = state.batteryUnrestricted,
        onAllow = { requestBatteryExemption(context, battery) },
    )
    Button(onClick = {
        if (OemBackgroundSettings.needsHelp(Build.MANUFACTURER)) showMakerScreen = true else vm.completePermissions()
    }) { Text("Continue") }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onAllow: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (granted) "Allowed" else "Not allowed",
                style = MaterialTheme.typography.bodySmall,
                color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
        if (!granted) OutlinedButton(onClick = onAllow) { Text("Allow") }
    }
}

@Composable
private fun MakerBackgroundHelp(onDone: () -> Unit) {
    val context = LocalContext.current
    val maker = Build.MANUFACTURER.trim().replaceFirstChar { it.uppercase() }
    Text("One more setting for your $maker phone", style = MaterialTheme.typography.titleSmall)
    Text(
        "$maker phones can stop apps that run in the background. Turn on Autostart (or allow " +
            "background activity) for QualityHoarder, so it keeps listening for your Analyze taps.",
    )
    Button(onClick = { openMakerSettings(context) }) { Text("Open settings") }
    TextButton(onClick = onDone) { Text("Done") }
}

/** Tries each of the maker's screens, then the app's info page. */
private fun openMakerSettings(context: Context) {
    for (target in OemBackgroundSettings.targets(Build.MANUFACTURER)) {
        try {
            context.startActivity(Intent().setClassName(target.pkg, target.cls))
            return
        } catch (e: ActivityNotFoundException) {
            // Not on this phone's version: try the next one.
        } catch (e: SecurityException) {
            // Not exported to us: try the next one.
        }
    }
    openAppDetails(context)
}

@SuppressLint("BatteryLife") // Sideloaded; the listener must survive Doze to answer taps.
private fun requestBatteryExemption(context: Context, launcher: ActivityResultLauncher<Intent>) {
    val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    try {
        launcher.launch(ask)
    } catch (e: ActivityNotFoundException) {
        try {
            launcher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            openAppDetails(context)
        }
    }
}

private fun openAppDetails(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
    } catch (e: ActivityNotFoundException) {
        // No settings app: nothing more to try.
    }
}
