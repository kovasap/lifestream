package com.lifestream.app.notifications

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lifestream.app.data.GoogleAuthManager
import com.lifestream.app.data.LifestreamRepository
import java.util.concurrent.TimeUnit

class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repo = LifestreamRepository(applicationContext)
        val resendNotifications = inputData.getBoolean(KEY_RESEND_NOTIFICATIONS, false)
        if (repo.storageMode != "google") {
            if (resendNotifications) {
                NotificationReceiver.resendActiveTaskNotifications(applicationContext, repo.loadCachedEntries())
            }
            return Result.success()
        }

        val token = GoogleAuthManager.getAccessTokenSilently(applicationContext)
        if (token == null) {
            if (resendNotifications) {
                NotificationReceiver.resendActiveTaskNotifications(applicationContext, repo.loadCachedEntries())
            }
            // If we have pending offline edits and Play Services transiently failed on reconnect,
            // retry with backoff instead of silently dropping the upload job.
            return if (repo.hasPendingLocalChanges() && runAttemptCount < 4) {
                Result.retry()
            } else {
                Result.success()
            }
        }

        return try {
            // Both DIR_PUSH and DIR_PULL run 3-way merge-aware sync under the shared Mutex:
            // - Pending local changes (app, widget, or notification edits made offline) are
            //   3-way merged with remote changes before writing so neither side's edits are lost.
            // - Clean pulls fetch fresh remote updates and refresh cache, widgets, and notifications.
            repo.syncAllWithGoogle(token, broadcastIfChanged = true)
            if (resendNotifications) {
                NotificationReceiver.resendActiveTaskNotifications(applicationContext, repo.loadCachedEntries())
            }
            Result.success()
        } catch (_: Exception) {
            if (resendNotifications && runAttemptCount == 0) {
                NotificationReceiver.resendActiveTaskNotifications(applicationContext, repo.loadCachedEntries())
            }
            if (runAttemptCount < 6) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val KEY_DIRECTION = "direction"
        private const val KEY_RESEND_NOTIFICATIONS = "resend_notifications"
        private const val DIR_PULL = "pull"
        private const val DIR_PUSH = "push"
        private const val PERIODIC_NAME = "lifestream_periodic_sync"
        private const val UPLOAD_NAME = "lifestream_upload_sync"
        private const val REFRESH_NAME = "lifestream_refresh_sync"

        private fun networkConstraints(): Constraints =
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

        fun schedulePeriodicSync(context: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(networkConstraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setInputData(workDataOf(KEY_DIRECTION to DIR_PULL))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }

        fun enqueueImmediateUpload(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(networkConstraints())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .setInputData(workDataOf(KEY_DIRECTION to DIR_PUSH))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UPLOAD_NAME,
                ExistingWorkPolicy.REPLACE,
                req
            )
        }

        fun enqueueImmediatePull(context: Context, resendNotifications: Boolean = false) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(networkConstraints())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .setInputData(
                    workDataOf(
                        KEY_DIRECTION to DIR_PULL,
                        KEY_RESEND_NOTIFICATIONS to resendNotifications
                    )
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                REFRESH_NAME,
                ExistingWorkPolicy.REPLACE,
                req
            )
        }
    }
}
