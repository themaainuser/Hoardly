package com.qualityhoarder.bot

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Every 15 min: restarts the listener if it died (spec §7.4). Scheduled by [ListenerControl.start]. */
class ListenerWatchdogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!ListenerControl.running.value) ListenerControl.startIfConfigured(applicationContext)
        return Result.success()
    }
}
