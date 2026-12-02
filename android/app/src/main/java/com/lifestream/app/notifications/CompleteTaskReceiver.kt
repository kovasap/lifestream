package com.lifestream.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.lifestream.app.data.LifestreamRepository

/**
 * Handles the "Mark Complete" action button directly from a daily task notification.
 * Marks the task completed locally, cancels the notification, refreshes the widget & WebView,
 * and triggers a background Google Sheets sync.
 */
class CompleteTaskReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_MARK_COMPLETE) return
        val entryId = intent.getStringExtra(EXTRA_ENTRY_ID) ?: return
        val occurrenceDate = intent.getStringExtra(EXTRA_OCCURRENCE_DATE)
        val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)

        val repo = LifestreamRepository(context)
        repo.toggleTaskCompleted(entryId, forceCompleted = true, occurrenceDate = occurrenceDate)

        if (notifId != -1) {
            NotificationManagerCompat.from(context).cancel(notifId)
        }
    }

    companion object {
        const val ACTION_MARK_COMPLETE = "com.lifestream.app.ACTION_MARK_TASK_COMPLETE"
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_OCCURRENCE_DATE = "occurrence_date"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }
}
