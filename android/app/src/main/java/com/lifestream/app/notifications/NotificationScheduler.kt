package com.lifestream.app.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.lifestream.app.data.AppSettings
import com.lifestream.app.data.Entry
import java.time.LocalDateTime
import java.time.ZoneId

object NotificationScheduler {
    private const val PREFS_ALARMS = "lifestream_alarms"
    private const val KEY_SCHEDULED_EVENT_CODES = "event_request_codes"
    private const val DAILY_TASKS_REQUEST_CODE = 700_001

    private fun alarmManager(context: Context): AlarmManager? =
        context.getSystemService(AlarmManager::class.java)

    private fun scheduleAlarm(am: AlarmManager, triggerAtMillis: Long, pendingIntent: PendingIntent) {
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }
        if (canExact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
    }

    fun rescheduleAll(context: Context, entries: List<Entry>, settings: AppSettings) {
        val am = alarmManager(context) ?: return
        cancelScheduledEvents(context, am)

        val now = LocalDateTime.now()
        val zone = ZoneId.systemDefault()

        // 1. Schedule upcoming Event notifications (e.g. 15 min before start)
        val plannedEvents = NotificationPlanner.upcomingEventAlerts(entries, now, zone, settings)
        val codes = mutableSetOf<String>()
        for (alert in plannedEvents) {
            val reqCode = 800_000 + (alert.entry.id.hashCode() and 0x7FFF)
            val intent = Intent(context, NotificationReceiver::class.java).apply {
                action = NotificationReceiver.ACTION_EVENT_ALERT
                putExtra(NotificationReceiver.EXTRA_ENTRY_ID, alert.entry.id)
                putExtra(NotificationReceiver.EXTRA_TITLE, alert.entry.text.ifBlank { "Upcoming event" })
                putExtra(NotificationReceiver.EXTRA_TIME_LABEL, alert.entry.formattedTime12h())
                putExtra(NotificationReceiver.EXTRA_LEAD_MINUTES, settings.eventLeadMinutes)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            scheduleAlarm(am, alert.triggerAtMillis, pi)
            codes.add(reqCode.toString())
        }
        context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_SCHEDULED_EVENT_CODES, codes)
            .apply()

        // 2. Schedule daily Tasks reminder alarm (e.g. 9:00 AM local time)
        scheduleDailyTasksAlarm(context, settings)
    }

    fun scheduleDailyTasksAlarm(context: Context, settings: AppSettings) {
        val am = alarmManager(context) ?: return
        val triggerAt = NotificationPlanner.nextDailyTaskReminderMillis(
            LocalDateTime.now(),
            ZoneId.systemDefault(),
            settings
        )
        val intent = Intent(context, NotificationReceiver::class.java).apply {
            action = NotificationReceiver.ACTION_DAILY_TASKS
        }
        val pi = PendingIntent.getBroadcast(
            context,
            DAILY_TASKS_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleAlarm(am, triggerAt, pi)
    }

    fun cancelAll(context: Context) {
        val am = alarmManager(context) ?: return
        cancelScheduledEvents(context, am)
        val dailyIntent = Intent(context, NotificationReceiver::class.java).apply {
            action = NotificationReceiver.ACTION_DAILY_TASKS
        }
        val dailyPi = PendingIntent.getBroadcast(
            context,
            DAILY_TASKS_REQUEST_CODE,
            dailyIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (dailyPi != null) {
            am.cancel(dailyPi)
            dailyPi.cancel()
        }
    }

    private fun cancelScheduledEvents(context: Context, am: AlarmManager) {
        val prefs = context.getSharedPreferences(PREFS_ALARMS, Context.MODE_PRIVATE)
        val prevCodes = prefs.getStringSet(KEY_SCHEDULED_EVENT_CODES, emptySet()).orEmpty()
        for (codeStr in prevCodes) {
            val code = codeStr.toIntOrNull() ?: continue
            val intent = Intent(context, NotificationReceiver::class.java).apply {
                action = NotificationReceiver.ACTION_EVENT_ALERT
            }
            val pi = PendingIntent.getBroadcast(
                context,
                code,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        }
        prefs.edit().remove(KEY_SCHEDULED_EVENT_CODES).apply()
    }
}
