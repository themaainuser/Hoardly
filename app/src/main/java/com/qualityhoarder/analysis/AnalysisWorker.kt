package com.qualityhoarder.analysis

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.qualityhoarder.backup.BackupScheduler
import com.qualityhoarder.core.AppSettings
import com.qualityhoarder.core.InstagramSession
import com.qualityhoarder.core.KeystoreSecretStore
import com.qualityhoarder.core.SecretKey
import com.qualityhoarder.core.SecretStore
import com.qualityhoarder.data.AppDatabase
import com.qualityhoarder.data.RoomSaveRepository
import com.qualityhoarder.media.YtDlpMediaFetcher
import com.qualityhoarder.telegram.HttpTelegramApi
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.OkHttpClient

/**
 * Runs one analysis or revision (R13r-1) as WorkManager work, so it survives the listener
 * stopping. The OpenRouter key is read from the encrypted store here and handed only to
 * [OpenRouterClient]; it is never logged.
 */
class AnalysisWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val placeholder = inputData.getLong(KEY_PLACEHOLDER, -1L)
        if (placeholder < 0) return Result.failure()
        val store = store(applicationContext)
        return try {
            when (run(store, placeholder)) {
                JobOutcome.RETRY -> Result.retry()
                JobOutcome.DONE -> {
                    store.delete(placeholder)
                    Result.success()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // E.g. the database couldn't open; the placeholder can't be updated without it either.
            Log.w(TAG, "The analysis failed unexpectedly (${e.javaClass.simpleName})")
            store.delete(placeholder)
            Result.success()
        }
    }

    private suspend fun run(store: AnalysisJobStore, placeholder: Long): JobOutcome {
        val ctx = applicationContext
        val settings = AppSettings(ctx)
        val channelId = settings.snapshot().channelId ?: return JobOutcome.DONE
        val secrets = KeystoreSecretStore(ctx)
        val token = secrets.get(SecretKey.BOT_TOKEN)
        if (token.isNullOrBlank()) return JobOutcome.DONE

        // No logging interceptor: Telegram URLs carry the bot token. A post is never re-sent silently.
        val http = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        val telegram = HttpTelegramApi(token, http)
        val key = secrets.get(SecretKey.OPENROUTER_KEY)
        val cookieFile = File(ctx.noBackupFilesDir, "cookies-analysis-$placeholder.txt")
        try {
            val runner = AnalysisJobRunner(
                repo = RoomSaveRepository(AppDatabase.get(ctx)),
                telegram = telegram,
                channelId = channelId,
                model = OpenRouterClient(key.orEmpty()),
                video = TelegramOrYtDlpVideoSource(
                    telegram, YtDlpMediaFetcher(ctx), cookies = { instagramCookies(secrets, cookieFile) }, log = ::warn,
                ),
                sampler = AndroidMediaSampler(),
                ledger = settings,
                results = store,
                scheduleBackup = { BackupScheduler.schedule(ctx) },
                workDir = { File(ctx.cacheDir, "analysis/${it.saveId}-${it.placeholderMessageId}") },
                clock = System::currentTimeMillis,
                log = ::warn,
            )
            val job = store.read(placeholder)
            if (job == null) {
                // The payload is gone: turn the placeholder into a retry prompt rather than leave it spinning.
                runner.fail(inputData.getString(KEY_SAVE_ID), placeholder, AnalysisJobRunner.MSG_UNEXPECTED)
                return JobOutcome.DONE
            }
            if (key.isNullOrBlank()) {
                runner.fail(job, AnalysisJobRunner.MSG_NO_KEY)
                return JobOutcome.DONE
            }
            return runner.run(job, runAttemptCount)
        } finally {
            cookieFile.delete()
        }
    }

    /** The Instagram session as a Netscape cookies file for yt-dlp, or null when not logged in. */
    private fun instagramCookies(secrets: SecretStore, file: File): File? {
        val session = secrets.get(SecretKey.INSTAGRAM_COOKIES)
            ?.let { runCatching { InstagramSession.fromJson(it) }.getOrNull() }
        if (session == null || !session.isLoggedIn) return null
        file.parentFile?.mkdirs()
        file.writeText(session.toNetscape())
        return file
    }

    private fun warn(message: String) {
        Log.w(TAG, message)
    }

    companion object {
        const val KEY_PLACEHOLDER = "placeholderMessageId"
        const val KEY_KIND = "kind"
        const val KEY_SAVE_ID = "saveId"
        private const val TAG = "AnalysisWorker"

        fun workName(placeholderMessageId: Long) = "analysis-$placeholderMessageId"

        fun store(context: Context) =
            AnalysisJobStore(File(context.applicationContext.noBackupFilesDir, "analysis-jobs"))
    }
}

/**
 * Queues an [AnalysisWorker] (R13r-1): unique work `analysis-<placeholder>`, KEEP, on a connected
 * network. The job itself goes to [AnalysisJobStore]; the input data carries its kind, save id
 * and placeholder id.
 */
class WorkManagerAnalysisLauncher(context: Context) : AnalysisLauncher {
    private val app = context.applicationContext

    override fun launch(job: AnalysisJob) {
        AnalysisWorker.store(app).write(job)
        val kind = when (job) {
            is AnalysisJob.Analyze -> "analyze"
            is AnalysisJob.Refine -> "refine"
        }
        val request = OneTimeWorkRequestBuilder<AnalysisWorker>()
            .setInputData(
                workDataOf(
                    AnalysisWorker.KEY_PLACEHOLDER to job.placeholderMessageId,
                    AnalysisWorker.KEY_KIND to kind,
                    AnalysisWorker.KEY_SAVE_ID to job.saveId,
                ),
            )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(app)
            .enqueueUniqueWork(AnalysisWorker.workName(job.placeholderMessageId), ExistingWorkPolicy.KEEP, request)
    }
}
