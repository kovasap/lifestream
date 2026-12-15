package com.lifestream.app.notifications

import com.lifestream.app.data.AppSettings
import com.lifestream.app.data.Entry
import com.lifestream.app.data.EntryType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

data class PlannedEventAlert(
    val entry: Entry,
    val triggerAtMillis: Long,
    val eventStartMillis: Long
)

data class RescheduleOption(
    val label: String,
    val targetDate: LocalDate
)

data class ActiveTaskNotification(
    val notificationId: Int,
    val entryId: String?,
    val occurrenceDate: String?
)

/**
 * Pure notification planning logic (JVM unit-testable without Android framework mocks).
 */
object NotificationPlanner {

    private const val TASK_NOTIFICATION_ID_BASE = 600_000
    private const val TASK_NOTIFICATION_ID_MASK = 0x7FFF

    fun taskNotificationId(entryId: String): Int =
        TASK_NOTIFICATION_ID_BASE + (entryId.hashCode() and TASK_NOTIFICATION_ID_MASK)

    fun isTaskNotificationId(notificationId: Int): Boolean =
        notificationId in TASK_NOTIFICATION_ID_BASE..(TASK_NOTIFICATION_ID_BASE + TASK_NOTIFICATION_ID_MASK)

    /**
     * Returns the set of active task notification IDs that should be purged because their
     * corresponding task was completed (for its occurrence date if recurring) or deleted.
     */
    fun taskNotificationIdsToPurge(
        entries: List<Entry>,
        activeNotifications: List<ActiveTaskNotification>,
        today: LocalDate
    ): Set<Int> {
        if (activeNotifications.isEmpty()) return emptySet()
        val todayIso = today.toString()
        val byId = entries.associateBy { it.id }
        val tasksByNotifId = entries
            .filter { it.type == EntryType.TASK }
            .groupBy { taskNotificationId(it.id) }

        val toPurge = mutableSetOf<Int>()
        for (active in activeNotifications) {
            if (!isTaskNotificationId(active.notificationId)) continue
            val entryId = active.entryId
            if (!entryId.isNullOrBlank()) {
                val entry = byId[entryId]
                val shouldPurge = when {
                    entry == null || entry.type != EntryType.TASK -> true
                    entry.isRecurringTask() -> {
                        val occDate = Entry.normalizeDate(active.occurrenceDate) ?: todayIso
                        entry.isCompletedOnDate(occDate)
                    }
                    else -> entry.completed
                }
                if (shouldPurge) {
                    toPurge.add(active.notificationId)
                }
            } else {
                // Fallback for notifications posted before entryId extras were attached
                val candidates = tasksByNotifId[active.notificationId].orEmpty()
                val shouldPurge = candidates.isEmpty() || candidates.all { entry ->
                    if (entry.isRecurringTask()) {
                        val occDate = Entry.normalizeDate(active.occurrenceDate) ?: todayIso
                        entry.isCompletedOnDate(occDate)
                    } else {
                        entry.completed
                    }
                }
                if (shouldPurge) {
                    toPurge.add(active.notificationId)
                }
            }
        }
        return toPurge
    }

    fun upcomingEventAlerts(
        entries: List<Entry>,
        now: LocalDateTime,
        zone: ZoneId,
        settings: AppSettings,
        horizonHours: Long = 48
    ): List<PlannedEventAlert> {
        val nowMillis = now.atZone(zone).toInstant().toEpochMilli()
        val horizonMillis = now.plusHours(horizonHours).atZone(zone).toInstant().toEpochMilli()
        val leadMinutes = settings.eventLeadMinutes.toLong().coerceAtLeast(0L)
        val startDay = now.toLocalDate()
        val endDay = now.plusHours(horizonHours).toLocalDate()
        val alerts = mutableListOf<PlannedEventAlert>()

        for (entry in entries) {
            if (entry.type != EntryType.EVENT) continue
            val time = entry.parsedLocalTime() ?: continue
            val candidateDates = if (entry.isRecurring()) {
                val list = mutableListOf<LocalDate>()
                var d = startDay
                while (!d.isAfter(endDay)) {
                    if (Entry.recurrenceMatches(entry.date, entry.recurrence, d.toString())) {
                        list.add(d)
                    }
                    d = d.plusDays(1)
                }
                list
            } else {
                val parsed = try { LocalDate.parse(entry.date) } catch (_: Exception) { null }
                if (parsed != null) listOf(parsed) else emptyList()
            }

            for (date in candidateDates) {
                val startDateTime = LocalDateTime.of(date, time)
                val triggerDateTime = startDateTime.minusMinutes(leadMinutes)
                val startMillis = startDateTime.atZone(zone).toInstant().toEpochMilli()
                val triggerMillis = triggerDateTime.atZone(zone).toInstant().toEpochMilli()
                if (triggerMillis in (nowMillis + 1_000L)..horizonMillis) {
                    alerts.add(PlannedEventAlert(entry, triggerMillis, startMillis))
                }
            }
        }
        return alerts.sortedBy { it.triggerAtMillis }
    }

    fun nextDailyTaskReminderMillis(
        now: LocalDateTime,
        zone: ZoneId,
        settings: AppSettings
    ): Long {
        val todayAt = now.toLocalDate().atTime(
            settings.taskNotifyHour.coerceIn(0, 23),
            settings.taskNotifyMinute.coerceIn(0, 59)
        )
        val target = if (todayAt.isAfter(now)) todayAt else todayAt.plusDays(1)
        return target.atZone(zone).toInstant().toEpochMilli()
    }

    fun openTasksForDate(entries: List<Entry>, date: LocalDate): List<Entry> {
        val iso = date.toString()
        return Entry.sortEntries(entries).filter { e ->
            if (e.type != EntryType.TASK) return@filter false
            if (e.isRecurringTask()) {
                Entry.recurrenceMatches(e.date, e.recurrence, iso) && !e.completedDates.contains(iso)
            } else {
                !e.completed && e.date == iso
            }
        }
    }

    fun eventsForDate(entries: List<Entry>, date: LocalDate): List<Entry> {
        val iso = date.toString()
        return Entry.sortEntries(entries).filter { e ->
            if (e.type != EntryType.EVENT) return@filter false
            if (e.isRecurring()) {
                Entry.recurrenceMatches(e.date, e.recurrence, iso)
            } else {
                e.date == iso
            }
        }
    }

    fun rescheduleOptions(today: LocalDate): List<RescheduleOption> {
        val nextSaturday = today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY))
        return listOf(
            RescheduleOption("Tomorrow", today.plusDays(1)),
            RescheduleOption("In 2 days", today.plusDays(2)),
            RescheduleOption("In 3 days", today.plusDays(3)),
            RescheduleOption("Next Saturday", nextSaturday)
        )
    }
}
