package com.qualityhoarder.bot

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.qualityhoarder.core.AppSettings
import com.qualityhoarder.core.KeystoreSecretStore
import com.qualityhoarder.core.SecretKey
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Starts and stops [ListenerService], and tells the UI whether its polling loop is running. */
object ListenerControl {
    const val WATCHDOG_WORK = "listener-watchdog"

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private var activeLoops = 0

    /** Set while setup polls getUpdates itself: Telegram allows one poller per bot. */
    @Volatile private var held = false

    /** Starts the listener (unless setup holds it) and makes sure the watchdog is scheduled. */
    fun start(context: Context) {
        val app = context.applicationContext
        scheduleWatchdog(app)
        if (held) return
        try {
            ContextCompat.startForegroundService(app, Intent(app, ListenerService::class.java))
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException (API 31+) when started from the background,
            // e.g. by the watchdog without a battery exemption. The watchdog tries again later.
        }
    }

    /** Starts the listener only when the bot token and the channel are set up (boot, watchdog). */
    suspend fun startIfConfigured(context: Context) {
        val app = context.applicationContext
        val configured = withContext(Dispatchers.IO) {
            !KeystoreSecretStore(app).get(SecretKey.BOT_TOKEN).isNullOrBlank() &&
                AppSettings(app).snapshot().channelId != null
        }
        if (configured) start(app)
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        app.stopService(Intent(app, ListenerService::class.java))
    }

    /** Stops the listener and keeps it stopped until [release], so setup can poll. */
    fun hold(context: Context) {
        held = true
        stop(context)
    }

    fun release() {
        held = false
    }

    /** Waits (up to [timeoutMs]) until no polling loop is left, so setup's poll doesn't collide with it. */
    suspend fun awaitStopped(timeoutMs: Long = 5_000) {
        withTimeoutOrNull(timeoutMs) { running.first { !it } }
    }

    fun scheduleWatchdog(context: Context) {
        val request = PeriodicWorkRequestBuilder<ListenerWatchdogWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WATCHDOG_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Counted, so an old loop that ends after a new one started can't mark the listener stopped. */
    @Synchronized
    internal fun loopStarted() {
        activeLoops++
        _running.value = true
    }

    @Synchronized
    internal fun loopStopped() {
        activeLoops = (activeLoops - 1).coerceAtLeast(0)
        _running.value = activeLoops > 0
    }
}
