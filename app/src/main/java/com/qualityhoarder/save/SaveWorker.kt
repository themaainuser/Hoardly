package com.qualityhoarder.save

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.qualityhoarder.backup.BackupScheduler
import com.qualityhoarder.core.AppSettings
import com.qualityhoarder.core.InstagramSession
import com.qualityhoarder.core.KeystoreSecretStore
import com.qualityhoarder.core.SecretKey
import com.qualityhoarder.data.AppDatabase
import com.qualityhoarder.data.RoomSaveRepository
import com.qualityhoarder.data.SaveStatus
import com.qualityhoarder.instagram.InstagramCommentsClient
import com.qualityhoarder.link.InstagramHeadersInterceptor
import com.qualityhoarder.link.LinkResolver
import com.qualityhoarder.media.YtDlpMediaFetcher
import com.qualityhoarder.notify.Notifications
import com.qualityhoarder.telegram.HttpTelegramApi
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.OkHttpClient

/** Runs [SavePipeline] for one save as a WorkManager job. */
class SaveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val saveId: String? = params.inputData.getString(KEY_SAVE_ID)

    /** Used for expedited work before Android 12. */
    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(SaveStatus.DOWNLOADING)

    override suspend fun doWork(): Result {
        val saveId = saveId ?: return Result.failure()
        return try {
            save(saveId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // E.g. a full disk or a database error before the pipeline could store a curated error.
            Log.w(TAG, "The save failed unexpectedly (${e.javaClass.simpleName})")
            markUnfinished(saveId)
            Result.success()
        }
    }

    /** Marks the save failed and posts the failed notification, so it is never stuck as queued. */
    private suspend fun markUnfinished(saveId: String) {
        try {
            val repo = RoomSaveRepository(AppDatabase.get(applicationContext))
            val rec = repo.get(saveId)
            if (rec?.status == SaveStatus.IN_CHANNEL) return             // it made it to the channel
            rec?.let { repo.update(it.copy(status = SaveStatus.FAILED, error = MSG_UNFINISHED)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't mark the save failed (${e.javaClass.simpleName})")
        }
        Notifications.failed(applicationContext, saveId, MSG_UNFINISHED)
    }

    private suspend fun save(saveId: String): Result {
        val ctx = applicationContext
        showStep(SaveStatus.DOWNLOADING)

        val repo = RoomSaveRepository(AppDatabase.get(ctx))
        val settings = AppSettings(ctx).snapshot()
        val secrets = KeystoreSecretStore(ctx)
        val token = secrets.get(SecretKey.BOT_TOKEN)
        val channelId = settings.channelId
        if (token.isNullOrBlank() || channelId == null) {
            repo.get(saveId)?.let { repo.update(it.copy(status = SaveStatus.FAILED, error = MSG_NOT_SET_UP)) }
            Notifications.failed(ctx, saveId, MSG_NOT_SET_UP)
            return Result.success()
        }
        val session = secrets.get(SecretKey.INSTAGRAM_COOKIES)
            ?.let { runCatching { InstagramSession.fromJson(it) }.getOrNull() }
            ?: InstagramSession(emptyMap())

        // No logging interceptor anywhere: Telegram URLs carry the bot token.
        val http = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        // A failed upload is never re-sent silently; the pipeline's stored state decides what to retry.
        val telegramHttp = http.newBuilder().retryOnConnectionFailure(false).build()
        // A /share/ link saved before it could be resolved: Instagram gets the session, like the share sheet.
        val shareResolver = LinkResolver(http.newBuilder().addNetworkInterceptor(InstagramHeadersInterceptor({ session })).build())

        val cookieFile = File(ctx.noBackupFilesDir, "cookies-$saveId.txt")
        val pipeline = SavePipeline(
            repo = repo,
            media = YtDlpMediaFetcher(ctx),
            comments = InstagramCommentsSource(InstagramCommentsClient(http, session)),
            poster = TelegramChannelPoster(HttpTelegramApi(token, telegramHttp), channelId),
            thumbs = AndroidThumbnailer(),
            workDir = { workDir(ctx, it) },
            thumbDir = File(ctx.filesDir, "thumbs"),
            cookiesFile = {
                if (session.isLoggedIn) cookieFile.apply { writeText(session.toNetscape()) } else null
            },
            commentLimit = settings.commentLimit,
            clock = System::currentTimeMillis,
            onSaved = { BackupScheduler.schedule(applicationContext) },
            resolveShareLink = shareResolver::resolve,
        )
        pipeline.onStep = { showStep(it) }

        val result = try {
            pipeline.run(saveId)
        } finally {
            cookieFile.delete()
        }
        if (pipeline.lastSessionExpired) Notifications.sessionExpired(ctx)
        return when (result) {
            PipelineResult.Done -> {
                Notifications.saved(ctx, saveId)
                Result.success()
            }
            is PipelineResult.Retry -> Result.retry()
            is PipelineResult.Failed -> {
                Notifications.failed(ctx, saveId, result.userMessage)
                Result.success()
            }
        }
    }

    private suspend fun showStep(step: SaveStatus) {
        try {
            setForeground(foregroundInfo(step))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Starting a foreground service from the background can be refused; the work still runs.
        }
    }

    private fun foregroundInfo(step: SaveStatus): ForegroundInfo {
        val id = Notifications.progressId(saveId.orEmpty())
        val notification = Notifications.progress(applicationContext, step)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    companion object {
        const val KEY_SAVE_ID = "saveId"
        const val MSG_NOT_SET_UP = "Telegram: bot or channel not set up"
        const val MSG_UNFINISHED = "Couldn't finish saving. Tap Retry to try again."
        private const val TAG = "SaveWorker"

        /** A save's private temp folder: the download, yt-dlp's info JSON and the posted JSON. */
        fun workDir(context: Context, saveId: String): File = File(context.cacheDir, "saves/$saveId")
    }
}

object SaveScheduler {
    fun workName(saveId: String): String = "save-$saveId"

    /** Expedited when quota allows, needs a connected network, and keeps an already queued run. */
    fun enqueue(context: Context, saveId: String) {
        val request = OneTimeWorkRequestBuilder<SaveWorker>()
            .setInputData(workDataOf(SaveWorker.KEY_SAVE_ID to saveId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(workName(saveId), ExistingWorkPolicy.KEEP, request)
    }
}
