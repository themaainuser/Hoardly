package com.qualityhoarder.bot

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import com.qualityhoarder.analysis.WorkManagerAnalysisLauncher
import com.qualityhoarder.backup.AppSettingsBackupState
import com.qualityhoarder.backup.BackupManager
import com.qualityhoarder.backup.TelegramBackupTransport
import com.qualityhoarder.core.AppSettings
import com.qualityhoarder.core.KeystoreSecretStore
import com.qualityhoarder.core.SecretKey
import com.qualityhoarder.data.AppDatabase
import com.qualityhoarder.data.RoomSaveRepository
import com.qualityhoarder.data.SaveRepository
import com.qualityhoarder.notify.Notifications
import com.qualityhoarder.telegram.HttpTelegramApi
import com.qualityhoarder.telegram.TelegramApi
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Reads and stores the listener's state in [AppSettings]. */
class AppSettingsListenerStore(private val settings: AppSettings) : ListenerStore {
    override suspend fun read(): ListenerConfig {
        val s = settings.snapshot()
        return ListenerConfig(s.channelId, s.ownerUserId, s.updateOffset)
    }

    override suspend fun saveOffset(offset: Long) = settings.setUpdateOffset(offset)
}

/**
 * The `specialUse` foreground service that long-polls the owner's bot (spec §7.4). It stops itself
 * when the bot token or the channel is missing.
 */
class ListenerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!enterForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (loopJob?.isActive != true) loopJob = scope.launch { runLoop() }
        return START_STICKY
    }

    private fun enterForeground(): Boolean = try {
        val notification = Notifications.listener(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this, Notifications.LISTENER_NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(Notifications.LISTENER_NOTIFICATION_ID, notification)
        }
        true
    } catch (e: Exception) {
        // E.g. ForegroundServiceStartNotAllowedException: the watchdog tries again later.
        Log.w(TAG, "Couldn't enter the foreground (${e.javaClass.simpleName})")
        false
    }

    private suspend fun runLoop() {
        val ctx = applicationContext
        val settings = AppSettings(ctx)
        val secrets = KeystoreSecretStore(ctx)
        val token = secrets.get(SecretKey.BOT_TOKEN)
        if (token.isNullOrBlank() || settings.snapshot().channelId == null) {
            stopSelf()
            return
        }
        // Its own client with no logging interceptor: Telegram URLs carry the bot token. A post is
        // never re-sent silently; HttpTelegramApi derives its 70 s long-poll client from this one
        // and lets only the poll reconnect on its own.
        val http = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        val api = HttpTelegramApi(token, http)
        val repo = RoomSaveRepository(AppDatabase.get(ctx))
        val controller = BotController(
            api = api,
            repo = repo,
            channelId = { settings.snapshot().channelId },
            hasKey = { !secrets.get(SecretKey.OPENROUTER_KEY).isNullOrBlank() },
            restore = { mergeRestore(api, repo, settings) },
            launcher = WorkManagerAnalysisLauncher(ctx),
            tmpDir = File(ctx.cacheDir, "analysis"),
            clock = System::currentTimeMillis,
            log = { Log.w(TAG, it) },
        )
        val loop = ListenerLoop(
            api = api,
            store = AppSettingsListenerStore(settings),
            linkOf = { repo.link(it) },
            handler = controller,
            onUpdateError = { Log.w(TAG, "An update failed (${it.javaClass.simpleName})") },
        )
        ListenerControl.loopStarted()
        try {
            loop.run()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "The listener stopped (${e.javaClass.simpleName})")
        } finally {
            ListenerControl.loopStopped()
        }
        // The channel is gone (or the loop broke): stop; setup or the watchdog starts it again.
        stopSelf()
    }

    /** Adds the pinned backup's missing saves for a tapped save this phone doesn't know. */
    private suspend fun mergeRestore(api: TelegramApi, repo: SaveRepository, settings: AppSettings) {
        val channel = settings.snapshot().channelId ?: return
        BackupManager(
            repo = repo,
            transport = TelegramBackupTransport(api, channel),
            settings = AppSettingsBackupState(settings),
            tmpDir = File(applicationContext.cacheDir, "backup"),
            clock = System::currentTimeMillis,
        ).mergeRestore()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "ListenerService"
    }
}
