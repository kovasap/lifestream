package com.lifestream.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.lifestream.app.data.LifestreamRepository
import com.lifestream.app.notifications.NotificationChannels
import com.lifestream.app.notifications.NotificationScheduler
import com.lifestream.app.notifications.SyncWorker

class LifestreamApp : Application() {

    @Volatile
    private var lastNetworkTriggerAt = 0L

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)
        SyncWorker.schedulePeriodicSync(this)
        val repo = LifestreamRepository(this)
        if (repo.storageMode != null) {
            NotificationScheduler.rescheduleAll(this, repo.loadCachedEntries(), repo.getSettings())
        }
        if (repo.storageMode == "google") {
            if (repo.hasPendingLocalChanges()) {
                SyncWorker.enqueueImmediateUpload(this)
            } else {
                SyncWorker.enqueueImmediatePull(this)
            }
        }
        registerNetworkReconnectSync()
    }

    private fun registerNetworkReconnectSync() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val repo = LifestreamRepository(applicationContext)
                    if (repo.storageMode != "google") return
                    val now = System.currentTimeMillis()
                    if (now - lastNetworkTriggerAt < 5_000L) return
                    lastNetworkTriggerAt = now
                    if (repo.hasPendingLocalChanges()) {
                        SyncWorker.enqueueImmediateUpload(applicationContext)
                    } else {
                        SyncWorker.enqueueImmediatePull(applicationContext)
                    }
                }
            })
        } catch (_: Exception) {
            // Best-effort network observer; WorkManager NetworkType.CONNECTED remains as fallback.
        }
    }
}
