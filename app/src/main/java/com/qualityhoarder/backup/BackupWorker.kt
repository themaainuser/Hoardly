package com.qualityhoarder.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.qualityhoarder.core.AppSettings
import com.qualityhoarder.core.KeystoreSecretStore
import com.qualityhoarder.core.SecretKey
import com.qualityhoarder.data.AppDatabase
import com.qualityhoarder.data.RoomSaveRepository
import com.qualityhoarder.telegram.HttpTelegramApi
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** Publishes the pinned backup. Does nothing until the bot and channel are set up. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val appSettings = AppSettings(ctx)
        val channelId = appSettings.snapshot().channelId
        val token = KeystoreSecretStore(ctx).get(SecretKey.BOT_TOKEN)
        if (token.isNullOrBlank() || channelId == null) return Result.success()

        // No logging interceptor: Telegram URLs carry the bot token.
        val http = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        val manager = BackupManager(
            repo = RoomSaveRepository(AppDatabase.get(ctx)),
            transport = TelegramBackupTransport(HttpTelegramApi(token, http), channelId),
            settings = AppSettingsBackupState(appSettings),
            tmpDir = File(ctx.cacheDir, "backup"),
            clock = System::currentTimeMillis,
        )
        return try {
            manager.publish()
            Result.success()
        } catch (e: IOException) {
            Result.retry()
        }
    }
}

object BackupScheduler {
    fun schedule(context: Context) {
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setInitialDelay(60, TimeUnit.SECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("backup", ExistingWorkPolicy.KEEP, request)
    }
}
