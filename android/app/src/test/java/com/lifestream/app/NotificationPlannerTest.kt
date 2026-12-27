package com.lifestream.app

import com.lifestream.app.data.AppSettings
import com.lifestream.app.data.Entry
import com.lifestream.app.data.EntryType
import com.lifestream.app.notifications.ActiveTaskNotification
import com.lifestream.app.notifications.NotificationPlanner
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class NotificationPlannerTest {

    private val zone = ZoneId.of("America/Los_Angeles")

    @Test
    fun upcomingEventAlertsFireAtConfiguredLeadTime() {
        val now = LocalDateTime.of(2026, 12, 1, 14, 0)
        val settings = AppSettings(eventLeadMinutes = 15, taskNotifyHour = 9, taskNotifyMinute = 0)
        val entries = listOf(
            Entry("past", EntryType.EVENT, "2026-12-01", "13:30", text = "Past lunch"),
            Entry("too-soon", EntryType.EVENT, "2026-12-01", "14:10", text = "Already within lead"),
            Entry("soon", EntryType.EVENT, "2026-12-01", "15:00", text = "Dentist"),
            Entry("tomorrow", EntryType.EVENT, "2026-12-02", "10:00", text = "Standup"),
            Entry("far-future", EntryType.EVENT, "2026-12-20", "10:00", text = "Far away"),
            Entry("task-ignored", EntryType.TASK, "2026-12-01", text = "Not an event")
        )

        val alerts = NotificationPlanner.upcomingEventAlerts(entries, now, zone, settings)
        assertEquals(listOf("soon", "tomorrow"), alerts.map { it.entry.id })

        val expectedSoonTrigger = LocalDateTime.of(2026, 12, 1, 14, 45).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedSoonTrigger, alerts[0].triggerAtMillis)
    }

    @Test
    fun nextDailyTaskReminderRespectsCurrentTimeAndConfiguredHour() {
        val settings = AppSettings(eventLeadMinutes = 15, taskNotifyHour = 9, taskNotifyMinute = 0)

        val morning = LocalDateTime.of(2026, 12, 1, 8, 30)
        val sameDayMillis = NotificationPlanner.nextDailyTaskReminderMillis(morning, zone, settings)
        val sameDayDt = LocalDateTime.ofInstant(Instant.ofEpochMilli(sameDayMillis), zone)
        assertEquals(LocalDateTime.of(2026, 12, 1, 9, 0), sameDayDt)

        val afternoon = LocalDateTime.of(2026, 12, 1, 10, 0)
        val nextDayMillis = NotificationPlanner.nextDailyTaskReminderMillis(afternoon, zone, settings)
        val nextDayDt = LocalDateTime.ofInstant(Instant.ofEpochMilli(nextDayMillis), zone)
        assertEquals(LocalDateTime.of(2026, 12, 2, 9, 0), nextDayDt)
    }

    @Test
    fun openTasksForDateReturnsOnlyIncompleteTasksOnTargetDay() {
        val entries = listOf(
            Entry("t1", EntryType.TASK, "2026-12-01", order = 0.0, text = "Open task", completed = false),
            Entry("t2", EntryType.TASK, "2026-12-01", order = 1.0, text = "Done task", completed = true),
            Entry("t3", EntryType.TASK, "2026-12-02", order = 0.0, text = "Tomorrow task", completed = false),
            Entry("rec-open", EntryType.TASK, "2026-11-30", order = 2.0, text = "Daily stretch", recurrence = "daily", completedDates = setOf("2026-11-30")),
            Entry("rec-done", EntryType.TASK, "2026-11-30", order = 3.0, text = "Daily meds", recurrence = "daily", completedDates = setOf("2026-12-01")),
            Entry("e1", EntryType.EVENT, "2026-12-01", time = "10:00", text = "Event")
        )
        val todayTasks = NotificationPlanner.openTasksForDate(entries, LocalDate.of(2026, 12, 1))
        assertEquals(listOf("rec-open", "t1"), todayTasks.map { it.id })
    }

    @Test
    fun eventsForDateReturnsEventsChronologicallyOnTargetDay() {
        val entries = listOf(
            Entry("e2", EntryType.EVENT, "2026-12-01", time = "17:00", text = "Dentist"),
            Entry("e1", EntryType.EVENT, "2026-12-01", time = "09:30", text = "Standup"),
            Entry("e-rec", EntryType.EVENT, "2026-11-30", time = "11:00", text = "Mon/Tue/Thu Sync", recurrence = "days:mon,tue,thu"),
            Entry("e3", EntryType.EVENT, "2026-12-02", time = "12:00", text = "Lunch"),
            Entry("t1", EntryType.TASK, "2026-12-01", text = "Task")
        )
        // 2026-12-01 is Tuesday -> matches days:mon,tue,thu
        val tueEvents = NotificationPlanner.eventsForDate(entries, LocalDate.of(2026, 12, 1))
        assertEquals(listOf("e-rec", "e1", "e2"), tueEvents.map { it.id })
        // 2026-12-02 is Wednesday -> does NOT match days:mon,tue,thu
        val wedEvents = NotificationPlanner.eventsForDate(entries, LocalDate.of(2026, 12, 2))
        assertEquals(listOf("e3"), wedEvents.map { it.id })
    }

    @Test
    fun rescheduleOptionsComputeTomorrowTwoDaysThreeDaysAndNextSaturday() {
        // Tuesday, Dec 1, 2026 -> Next Saturday is Dec 5, 2026
        val tueOpts = NotificationPlanner.rescheduleOptions(LocalDate.of(2026, 12, 1))
        assertEquals(
            listOf("Tomorrow", "In 2 days", "In 3 days", "Next Saturday"),
            tueOpts.map { it.label }
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 2),
                LocalDate.of(2026, 12, 3),
                LocalDate.of(2026, 12, 4),
                LocalDate.of(2026, 12, 5)
            ),
            tueOpts.map { it.targetDate }
        )

        // Saturday, Dec 5, 2026 -> Next Saturday is Dec 12, 2026 (strictly next)
        val satOpts = NotificationPlanner.rescheduleOptions(LocalDate.of(2026, 12, 5))
        assertEquals(LocalDate.of(2026, 12, 12), satOpts.last().targetDate)
    }

    @Test
    fun taskNotificationIdsToPurgeSelectsCompletedDeletedAndRecurringOccurrenceTasks() {
        val today = LocalDate.of(2026, 12, 10)
        val entries = listOf(
            Entry("t-done", EntryType.TASK, "2026-12-10", text = "Done task", completed = true),
            Entry("t-open", EntryType.TASK, "2026-12-10", text = "Open task", completed = false),
            Entry(
                "rec-done-today",
                EntryType.TASK,
                "2026-12-01",
                text = "Vitamins",
                recurrence = "daily",
                completedDates = setOf("2026-12-10")
            ),
            Entry(
                "rec-done-yesterday",
                EntryType.TASK,
                "2026-12-01",
                text = "Stretch",
                recurrence = "daily",
                completedDates = setOf("2026-12-09")
            ),
            Entry("t-legacy-done", EntryType.TASK, "2026-12-10", text = "Legacy done", completed = true)
        )

        val doneId = NotificationPlanner.taskNotificationId("t-done")
        val openId = NotificationPlanner.taskNotificationId("t-open")
        val recDoneTodayId = NotificationPlanner.taskNotificationId("rec-done-today")
        val recDoneYestId = NotificationPlanner.taskNotificationId("rec-done-yesterday")
        val deletedId = NotificationPlanner.taskNotificationId("t-deleted")
        val legacyDoneId = NotificationPlanner.taskNotificationId("t-legacy-done")
        val eventId = 500_042

        val active = listOf(
            ActiveTaskNotification(doneId, "t-done", "2026-12-10"),
            ActiveTaskNotification(openId, "t-open", "2026-12-10"),
            ActiveTaskNotification(recDoneTodayId, "rec-done-today", "2026-12-10"),
            ActiveTaskNotification(recDoneYestId, "rec-done-yesterday", "2026-12-10"),
            ActiveTaskNotification(deletedId, "t-deleted", "2026-12-10"),
            ActiveTaskNotification(legacyDoneId, null, null),
            ActiveTaskNotification(eventId, "ev-1", "2026-12-10")
        )

        val toPurge = NotificationPlanner.taskNotificationIdsToPurge(entries, active, today)
        assertEquals(setOf(doneId, recDoneTodayId, deletedId, legacyDoneId), toPurge)
    }

    @Test
    fun taskNotificationIdsToPurgeIncludesTasksRescheduledToFuture() {
        val today = LocalDate.of(2026, 12, 10)
        val entries = listOf(
            Entry("t-future", EntryType.TASK, "2026-12-12", text = "Moved to future", completed = false),
            Entry("t-overdue", EntryType.TASK, "2026-12-08", text = "Still overdue", completed = false),
            Entry("t-today", EntryType.TASK, "2026-12-10", text = "Due today", completed = false)
        )
        val futureId = NotificationPlanner.taskNotificationId("t-future")
        val overdueId = NotificationPlanner.taskNotificationId("t-overdue")
        val todayId = NotificationPlanner.taskNotificationId("t-today")

        val active = listOf(
            ActiveTaskNotification(futureId, "t-future", "2026-12-10"),
            ActiveTaskNotification(overdueId, "t-overdue", "2026-12-08"),
            ActiveTaskNotification(todayId, "t-today", "2026-12-10")
        )

        val toPurge = NotificationPlanner.taskNotificationIdsToPurge(entries, active, today)
        assertEquals(setOf(futureId), toPurge)
    }

    @Test
    fun openDailyAndOverdueAlertsIncludesOverdueBeforeTodayAndSkipsCompletedAndFuture() {
        val today = LocalDate.of(2026, 12, 10)
        val entries = listOf(
            Entry("t-overdue", EntryType.TASK, "2026-12-07", text = "Pay bills", completed = false),
            Entry("t-overdue-done", EntryType.TASK, "2026-12-07", text = "Done old", completed = true),
            Entry("t-today", EntryType.TASK, "2026-12-10", text = "Buy milk", completed = false),
            Entry("t-tomorrow", EntryType.TASK, "2026-12-11", text = "Future task", completed = false),
            Entry(
                "rec-overdue",
                EntryType.TASK,
                "2026-12-01",
                text = "Wednesday vlog",
                recurrence = "days:wed",
                completedDates = setOf("2026-12-02")
            ),
            Entry(
                "rec-today-done",
                EntryType.TASK,
                "2026-12-01",
                text = "Daily meds",
                recurrence = "daily",
                completedDates = setOf("2026-12-10", "2026-12-09", "2026-12-08", "2026-12-07", "2026-12-06", "2026-12-05", "2026-12-04", "2026-12-03", "2026-12-02", "2026-12-01")
            )
        )
        // Dec 10, 2026 is Thursday; Dec 9 was Wednesday (uncompleted for rec-overdue)
        val alerts = NotificationPlanner.openDailyAndOverdueAlerts(entries, today)
        assertEquals(listOf("t-overdue", "rec-overdue", "t-today"), alerts.map { it.entry.id })
        assertEquals(listOf(true, true, false), alerts.map { it.overdue })
        assertEquals(listOf("2026-12-07", "2026-12-09", "2026-12-10"), alerts.map { it.occurrenceDate })
    }
}
