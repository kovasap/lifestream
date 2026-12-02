package com.lifestream.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.lifestream.app.data.LifestreamRepository

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            val repo = LifestreamRepository(context)
            SyncWorker.schedulePeriodicSync(context)
            if (repo.storageMode != null) {
                NotificationScheduler.rescheduleAll(
                    context,
                    repo.loadCachedEntries(),
                    repo.getSettings()
                )
                if (repo.storageMode == "google") {
                    SyncWorker.enqueueImmediatePull(context)
                }
            }
        }
    }
}
