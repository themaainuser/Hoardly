package com.qualityhoarder.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.qualityhoarder.save.SaveScheduler

/** The failed notification's Retry action: queues the save again. Not exported. */
class RetryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val saveId = intent.getStringExtra(EXTRA_SAVE_ID) ?: return
        NotificationManagerCompat.from(context).cancel(Notifications.resultId(saveId))
        SaveScheduler.enqueue(context, saveId)
    }

    companion object {
        private const val EXTRA_SAVE_ID = "saveId"

        fun intent(context: Context, saveId: String): Intent =
            Intent(context, RetryReceiver::class.java).putExtra(EXTRA_SAVE_ID, saveId)
    }
}
