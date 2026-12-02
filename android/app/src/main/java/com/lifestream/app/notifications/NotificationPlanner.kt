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

/**
 * Pure notification planning logic (JVM unit-testable without Android framework mocks).
 */
object NotificationPlanner {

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

        return entries.mapNotNull { entry ->
            if (entry.type != EntryType.EVENT) return@mapNotNull null
            val date = try {
                LocalDate.parse(entry.date)
            } catch (_: Exception) {
                return@mapNotNull null
            }
            val time = entry.parsedLocalTime() ?: return@mapNotNull null
            val startDateTime = LocalDateTime.of(date, time)
            val triggerDateTime = startDateTime.minusMinutes(leadMinutes)
            val startMillis = startDateTime.atZone(zone).toInstant().toEpochMilli()
            val triggerMillis = triggerDateTime.atZone(zone).toInstant().toEpochMilli()

            if (triggerMillis in (nowMillis + 1_000L)..horizonMillis) {
                PlannedEventAlert(entry, triggerMillis, startMillis)
            } else {
                null
            }
        }.sortedBy { it.triggerAtMillis }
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
        return Entry.sortEntries(entries).filter {
            it.type == EntryType.EVENT && it.date == iso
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
