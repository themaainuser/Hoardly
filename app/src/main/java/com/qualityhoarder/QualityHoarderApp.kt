package com.qualityhoarder

import android.app.Application
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.qualityhoarder.bot.ListenerControl
import com.qualityhoarder.media.YtDlpUpdateWorker
import com.qualityhoarder.notify.Notifications
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class QualityHoarderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannels(this)
        try {
            scheduleJobs()
        } catch (e: Throwable) {
            Log.e("QualityHoarderApp", "scheduling periodic jobs failed", e)
        }
        thread(name = "ytdlp-init") {
            try {
                YoutubeDL.getInstance().init(this)
                FFmpeg.getInstance().init(this)
            } catch (e: Throwable) {
                Log.e("QualityHoarderApp", "youtubedl/ffmpeg init failed", e)
            }
        }
    }

    private fun scheduleJobs() {
        val work = WorkManager.getInstance(this)
        val ytDlp = PeriodicWorkRequestBuilder<YtDlpUpdateWorker>(7, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .build()
        work.enqueueUniquePeriodicWork(YtDlpUpdateWorker.NAME, ExistingPeriodicWorkPolicy.KEEP, ytDlp)
        // Task 13: enqueue "openai-janitor" (daily, KEEP) once OpenAiFileJanitorWorker exists.
        ListenerControl.scheduleWatchdog(this)
    }
}
