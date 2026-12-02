package com.lifestream.app

import android.app.Application
import com.lifestream.app.data.LifestreamRepository
import com.lifestream.app.notifications.NotificationChannels
import com.lifestream.app.notifications.NotificationScheduler
import com.lifestream.app.notifications.SyncWorker

class LifestreamApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)
        SyncWorker.schedulePeriodicSync(this)
        val repo = LifestreamRepository(this)
        if (repo.storageMode != null) {
            NotificationScheduler.rescheduleAll(this, repo.loadCachedEntries(), repo.getSettings())
        }
    }
}
