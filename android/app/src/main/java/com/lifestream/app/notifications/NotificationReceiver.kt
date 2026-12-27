package com.lifestream.app.notifications

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.lifestream.app.R
import com.lifestream.app.data.Entry
import com.lifestream.app.data.GoogleAuthManager
import com.lifestream.app.data.LifestreamRepository
import com.lifestream.app.ui.MainActivity
import com.lifestream.app.ui.RescheduleTaskActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class NotificationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        NotificationChannels.ensureCreated(context)
        when (intent.action) {
            ACTION_EVENT_ALERT -> {
                val entryId = intent.getStringExtra(EXTRA_ENTRY_ID) ?: ""
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Upcoming event"
                val timeLabel = intent.getStringExtra(EXTRA_TIME_LABEL) ?: ""
                val leadMin = intent.getIntExtra(EXTRA_LEAD_MINUTES, 15)
                postEventNotification(context, entryId, title, timeLabel, leadMin)
            }

            ACTION_DAILY_TASKS -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val repo = LifestreamRepository(context.applicationContext)
                        if (repo.storageMode == "google") {
                            try {
                                val token = GoogleAuthManager.getAccessTokenSilently(context.applicationContext)
                                if (token != null) {
                                    repo.loadFromGoogle(token)
                                }
                            } catch (_: Exception) {
                                // Fall back to cached entries when offline
                            }
                        }
                        val cachedEntries = repo.loadCachedEntries()
                        purgeCompletedTaskNotifications(context.applicationContext, cachedEntries)
                        val alerts = NotificationPlanner.openDailyAndOverdueAlerts(
                            cachedEntries,
                            LocalDate.now()
                        )
                        postTaskAlerts(context.applicationContext, alerts)
                        NotificationScheduler.scheduleDailyTasksAlarm(context.applicationContext, repo.getSettings())
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_EVENT_ALERT = "com.lifestream.app.ACTION_EVENT_ALERT"
        const val ACTION_DAILY_TASKS = "com.lifestream.app.ACTION_DAILY_TASKS"
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_OCCURRENCE_DATE = "occurrence_date"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TIME_LABEL = "time_label"
        const val EXTRA_LEAD_MINUTES = "lead_minutes"

        private const val LEGACY_SUMMARY_ID_TASKS = 900_000

        fun hasNotificationPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        private fun openEntryPendingIntent(context: Context, entryId: String, reqCode: Int): PendingIntent {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (entryId.isNotBlank()) {
                    putExtra(MainActivity.EXTRA_SELECT_ENTRY_ID, entryId)
                }
            }
            return PendingIntent.getActivity(
                context,
                reqCode,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun postEventNotification(
            context: Context,
            entryId: String,
            title: String,
            timeLabel: String,
            leadMinutes: Int
        ) {
            if (!hasNotificationPermission(context)) return
            val notifId = 500_000 + (entryId.hashCode() and 0x7FFF)
            val subtitle = buildString {
                if (timeLabel.isNotBlank()) append("Starts at $timeLabel")
                if (leadMinutes > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("in $leadMinutes min")
                }
            }.ifBlank { "Starting soon" }

            val notification = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_EVENTS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_EVENT)
                .setAutoCancel(true)
                .setContentIntent(openEntryPendingIntent(context, entryId, notifId))
                .build()

            NotificationManagerCompat.from(context).notify(notifId, notification)
        }

        private fun formatShortDateLabel(isoDate: String): String {
            return try {
                LocalDate.parse(isoDate).format(DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()))
            } catch (_: Exception) {
                isoDate
            }
        }

        fun postSingleTaskNotification(context: Context, task: Entry, silent: Boolean = false) {
            val todayIso = LocalDate.now().toString()
            val occDate = if (!task.isRecurringTask() && task.date.isNotBlank()) task.date else todayIso
            val overdue = !task.isRecurringTask() && occDate < todayIso
            postSingleTaskNotification(
                context = context,
                alert = ActiveTaskAlert(entry = task, occurrenceDate = occDate, overdue = overdue),
                silent = silent
            )
        }

        fun postSingleTaskNotification(context: Context, alert: ActiveTaskAlert, silent: Boolean = false) {
            if (!hasNotificationPermission(context)) return
            val task = alert.entry
            val notifId = NotificationPlanner.taskNotificationId(task.id)
            val occDate = alert.occurrenceDate

            val completeIntent = Intent(context, CompleteTaskReceiver::class.java).apply {
                action = CompleteTaskReceiver.ACTION_MARK_COMPLETE
                putExtra(CompleteTaskReceiver.EXTRA_ENTRY_ID, task.id)
                putExtra(CompleteTaskReceiver.EXTRA_OCCURRENCE_DATE, occDate)
                putExtra(CompleteTaskReceiver.EXTRA_NOTIFICATION_ID, notifId)
            }
            val completePendingIntent = PendingIntent.getBroadcast(
                context,
                notifId,
                completeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val rescheduleIntent = Intent(context, RescheduleTaskActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                putExtra(RescheduleTaskActivity.EXTRA_ENTRY_ID, task.id)
                putExtra(RescheduleTaskActivity.EXTRA_ENTRY_TEXT, task.text)
                putExtra(RescheduleTaskActivity.EXTRA_NOTIFICATION_ID, notifId)
            }
            val reschedulePendingIntent = PendingIntent.getActivity(
                context,
                notifId + 200_000,
                rescheduleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val metaExtras = Bundle().apply {
                putString(EXTRA_ENTRY_ID, task.id)
                putString(EXTRA_OCCURRENCE_DATE, occDate)
            }

            val subtitle = if (alert.overdue) {
                "Lifestream task · Overdue (${formatShortDateLabel(occDate)})"
            } else {
                "Lifestream task · Today"
            }

            // Do NOT attach a manual group + group summary here:
            // On Android, tapping a group summary with autoCancel or canceling the summary
            // when <= 1 child remains automatically dismisses all remaining child notifications.
            // Keeping each task notification independent lets the user interact with, complete,
            // or reschedule one notification without dismissing any others.
            val builder = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_TASKS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(task.text.ifBlank { if (alert.overdue) "Overdue task" else "Task due today" })
                .setContentText(subtitle)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .addExtras(metaExtras)
                .setContentIntent(openEntryPendingIntent(context, task.id, notifId + 100_000))
                .addAction(
                    R.drawable.ic_check_box_checked,
                    "Mark Complete",
                    completePendingIntent
                )
                .addAction(
                    R.drawable.ic_reschedule,
                    "Reschedule",
                    reschedulePendingIntent
                )

            if (silent) {
                builder.setSilent(true)
            }

            NotificationManagerCompat.from(context).notify(notifId, builder.build())
        }

        fun postTaskAlerts(context: Context, alerts: List<ActiveTaskAlert>) {
            if (alerts.isEmpty() || !hasNotificationPermission(context)) return
            alerts.forEachIndexed { idx, alert ->
                postSingleTaskNotification(context, alert, silent = idx > 0)
            }
        }

        fun postDailyTaskNotifications(context: Context, tasks: List<Entry>) {
            if (tasks.isEmpty() || !hasNotificationPermission(context)) return
            tasks.forEachIndexed { idx, task ->
                postSingleTaskNotification(context, task, silent = idx > 0)
            }
        }

        /**
         * Reconciles active notifications with the latest daily & overdue task state:
         * - Purges any notifications whose tasks were completed, deleted, or rescheduled into the future.
         * - Re-posts any daily or overdue task notifications that were previously dismissed
         *   (updating already-visible notifications silently and alerting at most once for newly posted ones).
         */
        fun resendActiveTaskNotifications(context: Context, entries: List<Entry>) {
            NotificationChannels.ensureCreated(context)
            purgeCompletedTaskNotifications(context, entries)
            if (!hasNotificationPermission(context)) return

            val nm = context.getSystemService(NotificationManager::class.java)
            val activeIds = try {
                nm?.activeNotifications.orEmpty().map { it.id }.toSet()
            } catch (_: Exception) {
                emptySet()
            }

            val alerts = NotificationPlanner.openDailyAndOverdueAlerts(entries, LocalDate.now())
            var alertedOnce = false
            for (alert in alerts) {
                val notifId = NotificationPlanner.taskNotificationId(alert.entry.id)
                val alreadyActive = notifId in activeIds
                val silent = alreadyActive || alertedOnce
                postSingleTaskNotification(context, alert, silent = silent)
                if (!alreadyActive) {
                    alertedOnce = true
                }
            }
        }

        /**
         * Purges only the active task notifications whose tasks have been completed (or deleted),
         * leaving all other task and event notifications untouched.
         */
        fun purgeCompletedTaskNotifications(context: Context, entries: List<Entry>) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val activeSbns = try {
                nm.activeNotifications.orEmpty()
            } catch (_: Exception) {
                return
            }

            val activeTaskSbns = activeSbns.filter { NotificationPlanner.isTaskNotificationId(it.id) }
            val hasLegacySummary = activeSbns.any { it.id == LEGACY_SUMMARY_ID_TASKS }
            if (activeTaskSbns.isEmpty()) {
                if (hasLegacySummary) nm.cancel(LEGACY_SUMMARY_ID_TASKS)
                return
            }

            val activeModels = activeTaskSbns.map { sbn ->
                val extras = sbn.notification?.extras
                ActiveTaskNotification(
                    notificationId = sbn.id,
                    entryId = extras?.getString(EXTRA_ENTRY_ID),
                    occurrenceDate = extras?.getString(EXTRA_OCCURRENCE_DATE)
                )
            }

            val toPurge = NotificationPlanner.taskNotificationIdsToPurge(
                entries = entries,
                activeNotifications = activeModels,
                today = LocalDate.now()
            )
            if (toPurge.isEmpty()) return

            for (id in toPurge) {
                nm.cancel(id)
            }

            // Only clear any legacy group summary if zero task notifications remain
            // (canceling a summary while children remain would dismiss those children on Android).
            if (hasLegacySummary && activeTaskSbns.all { it.id in toPurge }) {
                nm.cancel(LEGACY_SUMMARY_ID_TASKS)
            }
        }

        /**
         * Cancels only the specific task notification without affecting any other notifications.
         */
        fun cancelTaskNotification(context: Context, notificationId: Int) {
            if (notificationId == -1) return
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm == null) {
                NotificationManagerCompat.from(context).cancel(notificationId)
                return
            }
            nm.cancel(notificationId)
            val activeSbns = try {
                nm.activeNotifications.orEmpty()
            } catch (_: Exception) {
                return
            }
            val hasLegacySummary = activeSbns.any { it.id == LEGACY_SUMMARY_ID_TASKS }
            if (hasLegacySummary) {
                val remaining = activeSbns.filter {
                    NotificationPlanner.isTaskNotificationId(it.id) && it.id != notificationId
                }
                if (remaining.isEmpty()) {
                    nm.cancel(LEGACY_SUMMARY_ID_TASKS)
                }
            }
        }

        fun cancelAllActiveNotifications(context: Context) {
            NotificationManagerCompat.from(context).cancelAll()
        }

        /**
         * Immediately dispatches notifications for all events and all incomplete tasks on `today`.
         * Used by the Demo Mode "Test Notifications" button and Settings so the user can test
         * both event alerts and task "Mark Complete" actions on demand.
         */
        fun sendAllTodayNotifications(
            context: Context,
            entries: List<Entry>,
            leadMinutes: Int,
            includeFallbackSamples: Boolean = true
        ): Pair<Int, Int> {
            NotificationChannels.ensureCreated(context)
            if (!hasNotificationPermission(context)) return Pair(0, 0)

            val today = LocalDate.now()
            val todayEvents = NotificationPlanner.eventsForDate(entries, today)
            val taskAlerts = NotificationPlanner.openDailyAndOverdueAlerts(entries, today)

            val eventsToSend = if (todayEvents.isNotEmpty() || !includeFallbackSamples) {
                todayEvents
            } else {
                listOf(
                    Entry(
                        id = "sample-event-today",
                        type = com.lifestream.app.data.EntryType.EVENT,
                        date = today.toString(),
                        time = "17:00",
                        text = "Sample upcoming event"
                    )
                )
            }

            val alertsToSend = if (taskAlerts.isNotEmpty() || !includeFallbackSamples) {
                taskAlerts
            } else {
                listOf(
                    ActiveTaskAlert(
                        entry = Entry(
                            id = "sample-task-today",
                            type = com.lifestream.app.data.EntryType.TASK,
                            date = today.toString(),
                            text = "Sample daily task — tap Mark Complete"
                        ),
                        occurrenceDate = today.toString(),
                        overdue = false
                    )
                )
            }

            eventsToSend.forEach { ev ->
                postEventNotification(
                    context = context,
                    entryId = ev.id,
                    title = ev.text.ifBlank { "Upcoming event" },
                    timeLabel = ev.formattedTime12h(),
                    leadMinutes = leadMinutes
                )
            }

            postTaskAlerts(context, alertsToSend)
            return Pair(eventsToSend.size, alertsToSend.size)
        }
    }
}
