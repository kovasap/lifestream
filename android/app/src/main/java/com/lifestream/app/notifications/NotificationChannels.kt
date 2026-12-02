package com.lifestream.app.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object NotificationChannels {
    const val CHANNEL_EVENTS = "lifestream_upcoming_events"
    const val CHANNEL_TASKS = "lifestream_daily_tasks"

    fun ensureCreated(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val eventsChannel = NotificationChannel(
            CHANNEL_EVENTS,
            "Upcoming Events",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts before scheduled Lifestream events start."
        }

        val tasksChannel = NotificationChannel(
            CHANNEL_TASKS,
            "Daily Tasks",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Daily reminders for tasks due today, with one-tap Mark Complete."
        }

        manager.createNotificationChannel(eventsChannel)
        manager.createNotificationChannel(tasksChannel)
    }
}
