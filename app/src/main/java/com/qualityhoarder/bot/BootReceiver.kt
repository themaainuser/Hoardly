package com.qualityhoarder.bot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Starts the listener after the phone boots, once setup has a bot and a channel. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (!ListenerControl.running.value) ListenerControl.startIfConfigured(app)
            } catch (e: Exception) {
                // Reading the settings failed: the watchdog tries again within 15 min.
            } finally {
                pending.finish()
            }
        }
    }
}
