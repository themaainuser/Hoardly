package com.qualityhoarder.media

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.qualityhoarder.core.AppSettings
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class UpdateAction { RETRY, FAILURE }

/** "DONE" or "ALREADY_UP_TO_DATE" (a null status from the library means nothing changed). */
internal fun updateStatusName(status: String?): String = if (status == "DONE") "DONE" else "ALREADY_UP_TO_DATE"

internal fun updateFailureAction(runAttemptCount: Int): UpdateAction =
    if (runAttemptCount >= 3) UpdateAction.FAILURE else UpdateAction.RETRY

internal fun lastUpdatedText(millis: Long?, zone: ZoneId = ZoneId.systemDefault()): String =
    if (millis == null) "Never"
    else "Last updated: " + DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        .format(Instant.ofEpochMilli(millis).atZone(zone))

/** Text for the Settings button, from the states of the one-off update work; null when none has run. */
internal fun updateProgressText(states: List<WorkInfo.State>): String? {
    val state = states.firstOrNull() ?: return null
    return when (state) {
        WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED -> "Updating…"
        WorkInfo.State.SUCCEEDED -> "Downloader is up to date"
        WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> "Couldn't update the downloader"
    }
}

/** Updates yt-dlp. Runs weekly (unmetered), once on any network until the first success, and on demand from Settings. */
class YtDlpUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val ytdl = YoutubeDL.getInstance()
            ytdl.init(applicationContext)
            val status = ytdl.updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.STABLE)
            AppSettings(applicationContext).setYtDlpUpdatedAt(System.currentTimeMillis())
            Result.success(workDataOf("status" to updateStatusName(status?.name)))
        } catch (e: YoutubeDLException) {
            when (updateFailureAction(runAttemptCount)) {
                UpdateAction.RETRY -> Result.retry()
                UpdateAction.FAILURE -> Result.failure()
            }
        }
    }

    companion object {
        const val NAME = "yt-dlp-update"
        const val NOW_NAME = "yt-dlp-update-now"
        const val FIRST_NAME = "yt-dlp-update-first"

        fun updateNow(context: Context) = enqueueOnce(context, NOW_NAME)

        /**
         * The bundled yt-dlp is months old and the weekly update waits for Wi-Fi, so until one
         * update has succeeded, app start asks for one on any network.
         */
        fun updateFirst(context: Context) = enqueueOnce(context, FIRST_NAME)

        private fun enqueueOnce(context: Context, name: String) {
            val request = OneTimeWorkRequestBuilder<YtDlpUpdateWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
        }
    }
}
