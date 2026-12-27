package com.lifestream.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergerTest {

    @Test
    fun preservesDesktopTaskCompletionsWhenAndroidPushesDifferentEdit() {
        val t1 = Entry(id = "t1", type = EntryType.TASK, date = "2026-12-15", text = "Buy milk", completed = false, updatedAt = "2026-12-15T08:00:00Z")
        val t2 = Entry(id = "t2", type = EntryType.TASK, date = "2026-12-15", text = "Send email", completed = false, updatedAt = "2026-12-15T08:00:00Z")
        val t3 = Entry(id = "t3", type = EntryType.TASK, date = "2026-12-15", text = "Walk dog", completed = false, updatedAt = "2026-12-15T08:00:00Z")
        val base = listOf(t1, t2, t3)

        // Desktop checked off t1 and t2
        val remote = listOf(
            t1.copy(completed = true, updatedAt = "2026-12-15T09:00:00Z"),
            t2.copy(completed = true, updatedAt = "2026-12-15T09:01:00Z"),
            t3
        )
        // Android only checked off t3 from stale cache
        val local = listOf(
            t1,
            t2,
            t3.copy(completed = true, updatedAt = "2026-12-15T09:05:00Z")
        )

        val merged = SyncMerger.mergeEntries(base, local, remote).associateBy { it.id }
        assertTrue(merged["t1"]!!.completed)
        assertTrue(merged["t2"]!!.completed)
        assertTrue(merged["t3"]!!.completed)
    }

    @Test
    fun mergesRecurringCompletedDatesAndRespectsDeletionsAndCreations() {
        val rec = Entry(
            id = "rec1",
            type = EntryType.TASK,
            date = "2026-12-01",
            recurrence = "daily",
            text = "Meditate",
            completedDates = setOf("2026-12-10"),
            updatedAt = "2026-12-10T08:00:00Z"
        )
        val deletedRemote = Entry(id = "dr", type = EntryType.TASK, date = "2026-12-15", text = "Deleted on desktop", updatedAt = "2026-12-15T08:00:00Z")
        val deletedLocal = Entry(id = "dl", type = EntryType.TASK, date = "2026-12-15", text = "Deleted on phone", updatedAt = "2026-12-15T08:00:00Z")
        val base = listOf(rec, deletedRemote, deletedLocal)

        val remote = listOf(
            rec.copy(completedDates = setOf("2026-12-10", "2026-12-14"), updatedAt = "2026-12-14T10:00:00Z"),
            deletedLocal,
            Entry(id = "new-r", type = EntryType.TASK, date = "2026-12-15", text = "Added on desktop")
        )
        val local = listOf(
            rec.copy(completedDates = setOf("2026-12-10", "2026-12-15"), updatedAt = "2026-12-15T10:00:00Z"),
            deletedRemote,
            Entry(id = "new-l", type = EntryType.TASK, date = "2026-12-15", text = "Added on phone")
        )

        val merged = SyncMerger.mergeEntries(base, local, remote).associateBy { it.id }
        assertEquals(setOf("2026-12-10", "2026-12-14", "2026-12-15"), merged["rec1"]!!.completedDates)
        assertNull(merged["dr"])
        assertNull(merged["dl"])
        assertNotNull(merged["new-r"])
        assertNotNull(merged["new-l"])
    }

    @Test
    fun fallsBackToUpdatedAtWhenBaseIsMissing() {
        val localOld = Entry(id = "t1", type = EntryType.TASK, date = "2026-12-15", text = "Task", completed = false, updatedAt = "2026-12-15T08:00:00Z")
        val remoteNew = Entry(id = "t1", type = EntryType.TASK, date = "2026-12-15", text = "Task", completed = true, updatedAt = "2026-12-15T09:00:00Z")

        val merged = SyncMerger.mergeEntries(null, listOf(localOld), listOf(remoteNew))
        assertEquals(1, merged.size)
        assertTrue(merged[0].completed)
    }

    @Test
    fun mergesAspirationalIdeasAcrossDevices() {
        val i1 = Idea(id = "i1", text = "Kayak", size = IdeaSize.LARGE, order = 0.0, updatedAt = "2026-12-15T08:00:00Z", completed = false, iceboxed = false)
        val i2 = Idea(id = "i2", text = "Coffee", size = IdeaSize.SMALL, order = 1.0, updatedAt = "2026-12-15T08:00:00Z", completed = false, iceboxed = false)
        val base = listOf(i1, i2)

        val remote = listOf(i1.copy(size = IdeaSize.XL, completed = true, updatedAt = "2026-12-15T09:00:00Z"), i2)
        val local = listOf(i1, i2.copy(text = "Roast espresso", iceboxed = true, updatedAt = "2026-12-15T09:05:00Z"))

        val merged = SyncMerger.mergeIdeas(base, local, remote).associateBy { it.id }
        assertEquals(IdeaSize.XL, merged["i1"]!!.size)
        assertEquals(true, merged["i1"]!!.completed)
        assertEquals(false, merged["i1"]!!.iceboxed)
        assertEquals("Roast espresso", merged["i2"]!!.text)
        assertEquals(false, merged["i2"]!!.completed)
        assertEquals(true, merged["i2"]!!.iceboxed)
        assertFalse(SyncMerger.sameIdeaListContent(local, merged.values.toList()))

        val roundTrip = Idea.rowsToIdeas(Idea.ideasToRows(merged.values.toList())).associateBy { it.id }
        assertEquals(true, roundTrip["i1"]!!.completed)
        assertEquals(false, roundTrip["i1"]!!.iceboxed)
        assertEquals(false, roundTrip["i2"]!!.completed)
        assertEquals(true, roundTrip["i2"]!!.iceboxed)
    }

    @Test
    fun roundTripsAndMergesHabitStacksAcrossDevices() {
        val h1 = HabitStack(id = "h1", timing = "after", trigger = "pour coffee", actions = listOf("drink water", "stretch"), order = 0.0, updatedAt = "2026-12-18T08:00:00Z")
        val h2 = HabitStack(id = "h2", timing = "before", trigger = "close laptop", actions = listOf("tidy desk"), order = 1.0, updatedAt = "2026-12-18T08:01:00Z")
        val rows = HabitStack.habitsToRows(listOf(h1, h2))
        val parsed = HabitStack.rowsToHabits(rows)
        assertEquals(listOf("drink water", "stretch"), parsed[0].actions)
        assertEquals("after", parsed[0].timing)
        assertEquals("before", parsed[1].timing)

        val remote = listOf(h1.copy(actions = listOf("drink water", "take vitamins", "stretch"), updatedAt = "2026-12-18T09:00:00Z"), h2)
        val local = listOf(h1, h2.copy(timing = "after", trigger = "finish work", updatedAt = "2026-12-18T09:05:00Z"))
        val merged = SyncMerger.mergeHabits(listOf(h1, h2), local, remote).associateBy { it.id }
        assertEquals(listOf("drink water", "take vitamins", "stretch"), merged["h1"]!!.actions)
        assertEquals("finish work", merged["h2"]!!.trigger)
        assertEquals("after", merged["h2"]!!.timing)
    }
}
