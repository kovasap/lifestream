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
                        val todayTasks = NotificationPlanner.openTasksForDate(
                            repo.loadCachedEntries(),
                            LocalDate.now()
                        )
                        postDailyTaskNotifications(context.applicationContext, todayTasks)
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

        private const val GROUP_KEY_TASKS = "com.lifestream.app.GROUP_DAILY_TASKS"
        private const val SUMMARY_ID_TASKS = 900_000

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

        fun postSingleTaskNotification(context: Context, task: Entry) {
            if (!hasNotificationPermission(context)) return
            val notifId = NotificationPlanner.taskNotificationId(task.id)
            val occDate = LocalDate.now().toString()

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
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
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

            val notification = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_TASKS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(task.text.ifBlank { "Task due today" })
                .setContentText("Lifestream task · Today")
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setGroup(GROUP_KEY_TASKS)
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
                .build()

            NotificationManagerCompat.from(context).notify(notifId, notification)
        }

        fun postDailyTaskNotifications(context: Context, tasks: List<Entry>) {
            if (tasks.isEmpty() || !hasNotificationPermission(context)) return
            tasks.forEach { postSingleTaskNotification(context, it) }

            if (tasks.size > 1) {
                postTaskSummaryNotification(context, tasks.map { it.text.ifBlank { "Task" } }, silent = false)
            }
        }

        private fun postTaskSummaryNotification(
            context: Context,
            taskTitles: List<String>,
            silent: Boolean
        ) {
            if (taskTitles.size <= 1 || !hasNotificationPermission(context)) return
            val builder = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_TASKS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("${taskTitles.size} tasks for today")
                .setContentText(taskTitles.joinToString(" · "))
                .setGroup(GROUP_KEY_TASKS)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setContentIntent(openEntryPendingIntent(context, "", SUMMARY_ID_TASKS))
            if (silent) {
                builder.setSilent(true)
            }
            NotificationManagerCompat.from(context).notify(SUMMARY_ID_TASKS, builder.build())
        }

        /**
         * Purges any active task notifications whose tasks have been completed (or deleted),
         * and updates or dismisses the task group summary notification accordingly.
         */
        fun purgeCompletedTaskNotifications(context: Context, entries: List<Entry>) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val activeSbns = try {
                nm.activeNotifications.orEmpty()
            } catch (_: Exception) {
                return
            }

            val activeTaskSbns = activeSbns.filter { NotificationPlanner.isTaskNotificationId(it.id) }
            val hasSummary = activeSbns.any { it.id == SUMMARY_ID_TASKS }
            if (activeTaskSbns.isEmpty()) {
                if (hasSummary) nm.cancel(SUMMARY_ID_TASKS)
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

            if (hasSummary) {
                val remaining = activeTaskSbns.filterNot { it.id in toPurge }
                if (remaining.size <= 1) {
                    nm.cancel(SUMMARY_ID_TASKS)
                } else {
                    val remainingTitles = remaining.mapNotNull { sbn ->
                        sbn.notification?.extras?.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()
                            ?.takeIf { it.isNotBlank() }
                    }
                    if (remainingTitles.size > 1) {
                        postTaskSummaryNotification(context, remainingTitles, silent = true)
                    }
                }
            }
        }

        /**
         * Cancels a specific task notification and cleans up the group summary if <= 1 remains.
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
            val hasSummary = activeSbns.any { it.id == SUMMARY_ID_TASKS }
            if (!hasSummary) return
            val remaining = activeSbns.filter {
                NotificationPlanner.isTaskNotificationId(it.id) && it.id != notificationId
            }
            if (remaining.size <= 1) {
                nm.cancel(SUMMARY_ID_TASKS)
            } else {
                val remainingTitles = remaining.mapNotNull { sbn ->
                    sbn.notification?.extras?.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()
                        ?.takeIf { it.isNotBlank() }
                }
                if (remainingTitles.size > 1) {
                    postTaskSummaryNotification(context, remainingTitles, silent = true)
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
            val todayTasks = NotificationPlanner.openTasksForDate(entries, today)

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

            val tasksToSend = if (todayTasks.isNotEmpty() || !includeFallbackSamples) {
                todayTasks
            } else {
                listOf(
                    Entry(
                        id = "sample-task-today",
                        type = com.lifestream.app.data.EntryType.TASK,
                        date = today.toString(),
                        text = "Sample daily task — tap Mark Complete"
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

            postDailyTaskNotifications(context, tasksToSend)
            return Pair(eventsToSend.size, tasksToSend.size)
        }
    }
}
