package com.lifestream.app

import com.lifestream.app.data.Entry
import com.lifestream.app.data.EntryType
import com.lifestream.app.widget.LifestreamWidgetService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryTest {

    @Test
    fun sheetRowSerializationMatchesWebAppSchema() {
        val entries = listOf(
            Entry("e1", EntryType.EVENT, "2026-12-01", "14:30", 0.0, "Dentist", false, "2026-12-01T10:00:00Z", "2026-12-01T10:00:00Z", listOf("health", "personal")),
            Entry("t1", EntryType.TASK, "2026-12-01", "", 1.0, "Buy milk", true, "2026-12-01T10:01:00Z", "2026-12-01T10:01:00Z", listOf("errands")),
            Entry("t2", EntryType.TASK, "2026-12-01", "", 2.0, "Take vitamins", false, "2026-12-01T10:01:30Z", "2026-12-01T10:01:30Z", listOf("health"), "daily", setOf("2026-12-01")),
            Entry("o1", EntryType.OBSERVATION, "2026-12-01", "", 3.0, "Sunny morning\nWalked in park", false, "2026-12-01T10:02:00Z", "2026-12-01T10:02:00Z")
        )

        val rows = Entry.entriesToRows(entries)
        assertEquals(listOf("date", "text", "completed"), rows[0].subList(0, 3))
        assertEquals(Entry.SHEET_HEADERS, rows[0])
        assertEquals(5, rows.size)

        val parsed = Entry.rowsToEntries(rows)
        assertEquals(Entry.sortEntries(entries), parsed)
    }

    @Test
    fun jsonRoundTripPreservesAllFields() {
        val entries = listOf(
            Entry("e1", EntryType.EVENT, "2026-12-01", "09:05", 0.0, "Standup", false, "2026-12-01T08:00:00Z", "2026-12-01T08:00:00Z", listOf("work")),
            Entry("t1", EntryType.TASK, "2026-12-01", "", 2.0, "Ship Android APK", false, "2026-12-01T08:01:00Z", "2026-12-01T08:01:00Z", listOf("work", "mobile"), "weekly", setOf("2026-12-01"))
        )
        val json = Entry.listToJson(entries)
        val parsed = Entry.listFromJson(json)
        assertEquals(Entry.sortEntries(entries), parsed)
        assertEquals("9:05 AM", parsed[0].formattedTime12h())
        assertEquals("weekly", parsed[1].recurrence)
        assertEquals(setOf("2026-12-01"), parsed[1].completedDates)
        assertFalse(parsed[1].completed)
    }

    @Test
    fun truncatedGoogleSheetRowsParseCleanly() {
        val rows = listOf(
            listOf("id", "type", "date", "time", "order", "text", "completed"),
            listOf("r1", "TASK", "2026-12-01", "", "", "Call mom", "TRUE"),
            listOf("r2", "observation", "2026-12-01", "", "2", "Saw a rainbow"),
            listOf("", "", "", "", "", "")
        )
        val parsed = Entry.rowsToEntries(rows)
        assertEquals(2, parsed.size)
        assertEquals(EntryType.TASK, parsed[0].type)
        assertTrue(parsed[0].completed)
        assertEquals(EntryType.OBSERVATION, parsed[1].type)
        assertEquals(2.0, parsed[1].order, 0.001)
    }

    @Test
    fun moveEntryToDateUpdatesDateAndAppendsTaskOrder() {
        val entries = listOf(
            Entry("t1", EntryType.TASK, "2026-12-01", order = 0.0, text = "Reschedule me"),
            Entry("t2", EntryType.TASK, "2026-12-05", order = 1.0, text = "Existing Saturday task")
        )
        val moved = Entry.moveEntryToDate(entries, "t1", "2026-12-05", "2026-12-01T12:00:00Z")
        val t1 = moved.first { it.id == "t1" }
        assertEquals("2026-12-05", t1.date)
        assertEquals(2.0, t1.order, 0.001)
    }

    @Test
    fun customRecurrenceRulesMatchWebAppBehavior() {
        assertEquals("every:2w:sun", Entry.normalizeRecurrence("every:2w:sun"))
        assertEquals("every:2m:1sat", Entry.normalizeRecurrence("every:2m:1sat"))
        assertEquals("every:3m:4", Entry.normalizeRecurrence("every:3m:4"))

        // Every 2 weeks on Sun (started 2021-09-19)
        assertTrue(Entry.recurrenceMatches("2021-09-19", "every:2w:sun", "2026-12-06"))
        assertFalse(Entry.recurrenceMatches("2021-09-19", "every:2w:sun", "2026-12-13"))
        assertTrue(Entry.recurrenceMatches("2021-09-19", "every:2w:sun", "2026-12-20"))

        // Every 2 months on 1st Saturday (started 2023-08-05)
        assertTrue(Entry.recurrenceMatches("2023-08-05", "every:2m:1sat", "2026-12-05"))
        assertFalse(Entry.recurrenceMatches("2023-08-05", "every:2m:1sat", "2027-01-02"))
        assertTrue(Entry.recurrenceMatches("2023-08-05", "every:2m:1sat", "2027-02-06"))

        // Every 3 months on day 4 (started 2022-01-04)
        assertFalse(Entry.recurrenceMatches("2022-01-04", "every:3m:4", "2026-12-04"))
        assertTrue(Entry.recurrenceMatches("2022-01-04", "every:3m:4", "2027-01-04"))

        // Monthly on last Friday
        assertTrue(Entry.recurrenceMatches("2026-11-27", "every:1m:-1fri", "2026-12-25"))
        assertFalse(Entry.recurrenceMatches("2026-11-27", "every:1m:-1fri", "2026-12-18"))

        // Recurrence with |until:YYYY-MM-DD keeps past/inclusive dates and stops future ones
        assertEquals("daily|until:2026-12-14", Entry.normalizeRecurrence("daily|until:2026-12-14"))
        assertTrue(Entry.recurrenceMatches("2026-12-01", "daily|until:2026-12-14", "2026-12-10"))
        assertTrue(Entry.recurrenceMatches("2026-12-01", "daily|until:2026-12-14", "2026-12-14"))
        assertFalse(Entry.recurrenceMatches("2026-12-01", "daily|until:2026-12-14", "2026-12-15"))
    }

    @Test
    fun selectRecentPastObservationsReturnsLastNBeforeTodayChronologically() {
        val entries = listOf(
            Entry("o1", EntryType.OBSERVATION, "2026-12-01", order = 0.0, text = "Oldest"),
            Entry("o2", EntryType.OBSERVATION, "2026-12-05", order = 0.0, text = "Dec 5 note"),
            Entry("o3", EntryType.OBSERVATION, "2026-12-07", order = 0.0, text = "Dec 7 first"),
            Entry("o4", EntryType.OBSERVATION, "2026-12-07", order = 1.0, text = "Dec 7 second"),
            Entry("o5", EntryType.OBSERVATION, "2026-12-08", order = 0.0, text = "Yesterday"),
            Entry("o6", EntryType.OBSERVATION, "2026-12-09", order = 0.0, text = "Today obs"),
            Entry("t1", EntryType.TASK, "2026-12-08", order = 1.0, text = "Yesterday task")
        )
        val last4 = LifestreamWidgetService.selectRecentPastObservations(entries, "2026-12-09", 4)
        assertEquals(listOf("o2", "o3", "o4", "o5"), last4.map { it.id })

        val last2 = LifestreamWidgetService.selectRecentPastObservations(entries, "2026-12-09", 2)
        assertEquals(listOf("o4", "o5"), last2.map { it.id })
    }
}
