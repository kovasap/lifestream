package com.lifestream.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.floor

enum class EntryType(val wireName: String, val sortRank: Int) {
    EVENT("event", 0),
    TASK("task", 1),
    OBSERVATION("observation", 2);

    companion object {
        fun fromString(raw: String?): EntryType {
            return when (raw?.trim()?.lowercase(Locale.US)) {
                "event" -> EVENT
                "task" -> TASK
                "observation" -> OBSERVATION
                else -> OBSERVATION
            }
        }
    }
}

data class Entry(
    val id: String,
    val type: EntryType,
    val date: String,
    val time: String = "",
    val order: Double = 0.0,
    val text: String = "",
    val completed: Boolean = false,
    val createdAt: String = Instant.now().toString(),
    val updatedAt: String = createdAt
) {
    fun formattedTime12h(): String {
        val norm = normalizeTime(time)
        if (norm.isEmpty()) return ""
        val parts = norm.split(":")
        val h = parts[0].toIntOrNull() ?: return ""
        val m = parts[1]
        val period = if (h < 12) "AM" else "PM"
        val h12 = when {
            h == 0 -> 12
            h > 12 -> h - 12
            else -> h
        }
        return "$h12:$m $period"
    }

    fun parsedLocalTime(): LocalTime? {
        val norm = normalizeTime(time)
        if (norm.isEmpty()) return null
        return try {
            LocalTime.parse(norm, DateTimeFormatter.ofPattern("HH:mm"))
        } catch (_: Exception) {
            null
        }
    }

    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("type", type.wireName)
            put("date", date)
            put("time", if (type == EntryType.EVENT) normalizeTime(time) else "")
            put("order", order)
            put("text", text)
            put("completed", if (type == EntryType.TASK) completed else false)
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
        }
    }

    fun toSheetRow(): List<String> {
        val orderStr = if (order == floor(order)) order.toLong().toString() else order.toString()
        return listOf(
            id,
            type.wireName,
            date,
            if (type == EntryType.EVENT) normalizeTime(time) else "",
            orderStr,
            text,
            if (type == EntryType.TASK) if (completed) "true" else "false" else "",
            createdAt,
            updatedAt
        )
    }

    companion object {
        val SHEET_HEADERS = listOf(
            "id", "type", "date", "time", "order", "text", "completed", "created_at", "updated_at"
        )

        private val TIME_REGEX = Regex("^(\\d{1,2}):(\\d{2})(?::\\d{2})?$")

        fun normalizeTime(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            val match = TIME_REGEX.matchEntire(raw.trim()) ?: return ""
            val h = match.groupValues[1].toIntOrNull() ?: return ""
            val m = match.groupValues[2].toIntOrNull() ?: return ""
            if (h !in 0..23 || m !in 0..59) return ""
            return String.format(Locale.US, "%02d:%02d", h, m)
        }

        fun isValidDate(raw: String?): Boolean {
            if (raw.isNullOrBlank()) return false
            return try {
                LocalDate.parse(raw.trim())
                true
            } catch (_: Exception) {
                false
            }
        }

        private fun parseBool(raw: String?): Boolean {
            val s = raw?.trim()?.lowercase(Locale.US) ?: return false
            return s in setOf("true", "1", "yes", "y", "x")
        }

        fun fromJson(obj: JSONObject): Entry {
            val type = EntryType.fromString(obj.optString("type"))
            val rawDate = obj.optString("date")
            val safeDate = if (isValidDate(rawDate)) rawDate.trim() else LocalDate.now().toString()
            val now = Instant.now().toString()
            val rawId = obj.optString("id").trim()
            val created = obj.optString("createdAt").ifBlank { now }
            val updated = obj.optString("updatedAt").ifBlank { created }
            return Entry(
                id = rawId.ifEmpty { UUID.randomUUID().toString() },
                type = type,
                date = safeDate,
                time = if (type == EntryType.EVENT) normalizeTime(obj.optString("time")) else "",
                order = obj.optDouble("order", 0.0).let { if (it.isNaN()) 0.0 else it },
                text = obj.optString("text", ""),
                completed = if (type == EntryType.TASK) obj.optBoolean("completed", false) else false,
                createdAt = created,
                updatedAt = updated
            )
        }

        fun listToJson(entries: List<Entry>): String {
            val arr = JSONArray()
            sortEntries(entries).forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun listFromJson(jsonStr: String?): List<Entry> {
            if (jsonStr.isNullOrBlank()) return emptyList()
            val arr = JSONArray(jsonStr)
            val result = ArrayList<Entry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                result.add(fromJson(obj))
            }
            return sortEntries(result)
        }

        fun isHeaderRow(row: List<String>): Boolean {
            if (row.size < 2) return false
            return row[0].trim().equals("id", ignoreCase = true) &&
                row[1].trim().equals("type", ignoreCase = true)
        }

        fun fromSheetRow(row: List<String>, rowIdx: Int = 0): Entry? {
            fun col(i: Int): String = if (i < row.size) row[i] else ""
            val id = col(0).trim()
            val typeStr = col(1).trim()
            val dateStr = col(2).trim()
            val timeStr = col(3).trim()
            val orderStr = col(4).trim()
            val textStr = col(5)
            val completedStr = col(6).trim()
            val createdStr = col(7).trim()
            val updatedStr = col(8).trim()

            if (id.isEmpty() && typeStr.isEmpty() && dateStr.isEmpty() && textStr.isBlank()) {
                return null
            }

            val type = EntryType.fromString(typeStr)
            val now = Instant.now().toString()
            val created = createdStr.ifEmpty { now }
            val updated = updatedStr.ifEmpty { created }

            return Entry(
                id = id.ifEmpty { "row-$rowIdx-${UUID.randomUUID()}" },
                type = type,
                date = if (isValidDate(dateStr)) dateStr else LocalDate.now().toString(),
                time = if (type == EntryType.EVENT) normalizeTime(timeStr) else "",
                order = orderStr.toDoubleOrNull() ?: 0.0,
                text = textStr,
                completed = if (type == EntryType.TASK) parseBool(completedStr) else false,
                createdAt = created,
                updatedAt = updated
            )
        }

        fun rowsToEntries(rows: List<List<String>>): List<Entry> {
            if (rows.isEmpty()) return emptyList()
            val dataRows = if (isHeaderRow(rows.first())) rows.drop(1) else rows
            return sortEntries(
                dataRows.mapIndexedNotNull { idx, r -> fromSheetRow(r, idx) }
            )
        }

        fun entriesToRows(entries: List<Entry>): List<List<String>> {
            val out = ArrayList<List<String>>(entries.size + 1)
            out.add(SHEET_HEADERS)
            sortEntries(entries).forEach { out.add(it.toSheetRow()) }
            return out
        }

        fun sortEntries(entries: List<Entry>): List<Entry> {
            return entries.sortedWith(
                compareBy<Entry>(
                    { it.date },
                    { it.type.sortRank },
                    { if (it.type == EntryType.EVENT) it.time.ifBlank { "99:99" } else "" },
                    { if (it.type == EntryType.EVENT) 0.0 else it.order },
                    { it.createdAt },
                    { it.id }
                )
            )
        }

        fun moveEntryToDate(
            entries: List<Entry>,
            entryId: String,
            targetDate: String,
            now: String = Instant.now().toString()
        ): List<Entry> {
            if (!isValidDate(targetDate)) return entries
            val target = entries.firstOrNull { it.id == entryId } ?: return entries
            if (target.date == targetDate) return entries

            val nextOrder = if (target.type == EntryType.EVENT) {
                0.0
            } else {
                val existing = entries.filter { it.date == targetDate && it.type == target.type }
                if (existing.isEmpty()) 0.0 else existing.maxOf { it.order } + 1.0
            }

            return sortEntries(
                entries.map { e ->
                    if (e.id == entryId) {
                        e.copy(date = targetDate, order = nextOrder, updatedAt = now)
                    } else {
                        e
                    }
                }
            )
        }

        fun sampleDemoEntries(today: LocalDate = LocalDate.now()): List<Entry> {
            val now = Instant.now().toString()
            fun d(offset: Long) = today.plusDays(offset).toString()
            return sortEntries(
                listOf(
                    Entry("demo-yest-event", EntryType.EVENT, d(-1), "10:30", 0.0, "Coffee with Maya at Stumptown", false, now, now),
                    Entry("demo-yest-obs-1", EntryType.OBSERVATION, d(-1), "", 0.0, "Walked around the lake before sunset.", false, now, now),
                    Entry("demo-today-event-1", EntryType.EVENT, d(0), "09:30", 0.0, "Team sync & sprint planning", false, now, now),
                    Entry("demo-today-event-2", EntryType.EVENT, d(0), "17:00", 0.0, "Dentist appointment — Dr. Patel", false, now, now),
                    Entry("demo-today-task-1", EntryType.TASK, d(0), "", 0.0, "Review quarterly budget spreadsheet", false, now, now),
                    Entry("demo-today-task-2", EntryType.TASK, d(0), "", 1.0, "Water the indoor plants", true, now, now),
                    Entry("demo-today-obs-1", EntryType.OBSERVATION, d(0), "", 0.0, "Morning espresso hit the spot.", false, now, now),
                    Entry("demo-tom-event", EntryType.EVENT, d(1), "12:00", 0.0, "Lunch with Alex", false, now, now),
                    Entry("demo-tom-task", EntryType.TASK, d(1), "", 0.0, "Send flight confirmation to parents", false, now, now)
                )
            )
        }
    }
}
