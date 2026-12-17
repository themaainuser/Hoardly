package com.qualityhoarder

import android.app.Application
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.qualityhoarder.bot.ListenerControl
import com.qualityhoarder.data.AppDatabase
import com.qualityhoarder.data.RoomSaveRepository
import com.qualityhoarder.media.YtDlpUpdateWorker
import com.qualityhoarder.notify.Notifications
import com.qualityhoarder.save.SaveScheduler
import com.qualityhoarder.save.savesToResume
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

class QualityHoarderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannels(this)
        try {
            scheduleJobs()
        } catch (e: Throwable) {
            Log.e("QualityHoarderApp", "scheduling periodic jobs failed", e)
        }
        thread(name = "resume-saves") {
            try {
                runBlocking { resumeSaves() }
            } catch (e: Throwable) {
                Log.w("QualityHoarderApp", "Resuming saves failed (${e.javaClass.simpleName})")
            }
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

    /** Queues every save left unfinished ([savesToResume]); work already queued is kept. */
    private suspend fun resumeSaves() {
        val repo = RoomSaveRepository(AppDatabase.get(this))
        savesToResume(repo.all()).forEach { SaveScheduler.enqueue(this, it) }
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
