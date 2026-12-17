package com.qualityhoarder.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.qualityhoarder.data.SaveStatus
import com.qualityhoarder.ui.MainActivity

/** Notification channels and builders. Posting never crashes and is skipped without permission. */
object Notifications {
    const val CHANNEL_SAVES = "saves"
    const val CHANNEL_LISTENER = "listener"
    const val CHANNEL_ALERTS = "alerts"

    /** Id of the listener service's foreground notification. */
    const val LISTENER_NOTIFICATION_ID = 1001
    private const val SESSION_EXPIRED_ID = 1002

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_SAVES, "Saves", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CHANNEL_LISTENER, "Telegram listener", NotificationManager.IMPORTANCE_MIN),
                NotificationChannel(CHANNEL_ALERTS, "Alerts", NotificationManager.IMPORTANCE_HIGH),
            ),
        )
    }

    /** The save job's ongoing notification. */
    fun progressId(saveId: String): Int = "progress:$saveId".hashCode()

    /** The saved or failed notification, so a later result replaces an earlier one. */
    fun resultId(saveId: String): Int = "result:$saveId".hashCode()

    fun stepText(step: SaveStatus): String = when (step) {
        SaveStatus.COLLECTING -> "Collecting comments…"
        SaveStatus.UPLOADING -> "Uploading…"
        else -> "Downloading…"
    }

    /** For the save job's foreground service; shows the current step. */
    fun progress(context: Context, step: SaveStatus): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, CHANNEL_SAVES)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Saving to your channel")
            .setContentText(stepText(step))
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context))
            .build()
    }

    fun saved(context: Context, saveId: String) {
        val n = NotificationCompat.Builder(context, CHANNEL_SAVES)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Saved to your channel")
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        post(context, resultId(saveId), n)
    }

    /** [message] is a curated message, never raw error text. Retry re-queues the save. */
    fun failed(context: Context, saveId: String, message: String) {
        val retry = PendingIntent.getBroadcast(
            context, resultId(saveId), RetryReceiver.intent(context, saveId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_SAVES)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Save failed")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .addAction(android.R.drawable.ic_popup_sync, "Retry", retry)
            .build()
        post(context, resultId(saveId), n)
    }

    fun sessionExpired(context: Context) {
        val text = "Instagram login expired. Open QualityHoarder to log in again."
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Instagram login expired")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        post(context, SESSION_EXPIRED_ID, n)
    }

    /** For the listener service's foreground notification. */
    fun listener(context: Context): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, CHANNEL_LISTENER)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Listening for Telegram")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openApp(context))
            .build()
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // checked by canPost
    private fun post(context: Context, id: Int, notification: Notification) {
        if (!canPost(context)) return
        try {
            ensureChannels(context)
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: RuntimeException) {
            // A revoked permission or a system hiccup must not crash the save job.
        }
    }
}
