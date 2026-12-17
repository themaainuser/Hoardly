package com.qualityhoarder.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.qualityhoarder.data.AppDatabase
import com.qualityhoarder.data.RoomSaveRepository
import com.qualityhoarder.save.ManualRetry
import com.qualityhoarder.save.SaveScheduler
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The failed notification's Retry action: a manual retry, so the save's attempts start over
 * ([ManualRetry]) before it is queued again. Not exported.
 */
class RetryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val saveId = intent.getStringExtra(EXTRA_SAVE_ID) ?: return
        NotificationManagerCompat.from(context).cancel(Notifications.resultId(saveId))
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (ManualRetry.prepare(RoomSaveRepository(AppDatabase.get(app)), saveId)) {
                    SaveScheduler.enqueue(app, saveId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Retry failed (${e.javaClass.simpleName})")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "RetryReceiver"
        private const val EXTRA_SAVE_ID = "saveId"

        fun intent(context: Context, saveId: String): Intent =
            Intent(context, RetryReceiver::class.java).putExtra(EXTRA_SAVE_ID, saveId)
    }
}
