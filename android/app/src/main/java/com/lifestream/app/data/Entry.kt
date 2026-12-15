package com.lifestream.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.floor
import kotlin.math.min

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
    val updatedAt: String = createdAt,
    val tags: List<String> = emptyList(),
    val recurrence: String = "",
    val completedDates: Set<String> = emptySet()
) {
    fun supportsRecurrence(): Boolean = type == EntryType.TASK || type == EntryType.EVENT

    fun isRecurring(): Boolean = supportsRecurrence() && recurrence.isNotBlank()

    fun isRecurringTask(): Boolean = type == EntryType.TASK && recurrence.isNotBlank()

    fun isCompletedOnDate(dateIso: String): Boolean {
        if (type != EntryType.TASK) return false
        return if (isRecurringTask()) completedDates.contains(dateIso) else completed
    }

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
        val rec = if (supportsRecurrence()) normalizeRecurrence(recurrence) else ""
        return JSONObject().apply {
            put("id", id)
            put("type", type.wireName)
            put("date", date)
            put("time", if (type == EntryType.EVENT) normalizeTime(time) else "")
            put("order", order)
            put("text", text)
            put("completed", if (type == EntryType.TASK && rec.isEmpty()) completed else false)
            put("tags", JSONArray(normalizeTags(tags)))
            put("recurrence", rec)
            put("completedDates", JSONArray(completedDates.sorted()))
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
        }
    }

    fun toSheetRow(): List<String> {
        val rec = if (supportsRecurrence()) normalizeRecurrence(recurrence) else ""
        val orderStr = if (order == floor(order)) order.toLong().toString() else order.toString()
        val completedCell = if (type == EntryType.TASK && rec.isEmpty()) {
            if (completed) "TRUE" else "FALSE"
        } else {
            ""
        }
        val completedDatesCell = if (type == EntryType.TASK && rec.isNotEmpty()) {
            completedDates.sorted().joinToString(",")
        } else {
            ""
        }
        return listOf(
            date,
            text,
            completedCell,
            type.wireName,
            if (type == EntryType.EVENT) normalizeTime(time) else "",
            normalizeTags(tags).joinToString(", "),
            rec,
            completedDatesCell,
            orderStr,
            id,
            createdAt,
            updatedAt
        )
    }

    companion object {
        // User-facing columns first, metadata columns last (matches CLJS model.cljc)
        val SHEET_HEADERS = listOf(
            "date", "text", "completed", "type", "time", "tags", "recurrence", "completed_dates",
            "order", "id", "created_at", "updated_at"
        )

        private val LEGACY_SHEET_HEADERS = listOf(
            "id", "type", "date", "time", "order", "text", "completed", "created_at", "updated_at"
        )

        private val VALID_RECURRENCES = setOf("daily", "weekdays", "weekly", "monthly", "yearly")
        private val WEEKDAY_ORDER = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
        private val CUSTOM_REC_REGEX = Regex("^every:(\\d{1,2})([dwmy])(?::([a-z0-9,-]+))?$")
        private val NTH_WD_REGEX = Regex("^(-1|[1-5])(sun|mon|tue|wed|thu|fri|sat)$")
        private val UNTIL_REC_REGEX = Regex("^(.*?)\\|until:([^\\s|]+)$", RegexOption.IGNORE_CASE)
        private val TIME_REGEX = Regex("^(\\d{1,2}):(\\d{2})(?::\\d{2})?$")
        private val SLASH_YMD = Regex("^(\\d{4})/(\\d{1,2})/(\\d{1,2})$")
        private val SLASH_MDY = Regex("^(\\d{1,2})/(\\d{1,2})/(\\d{4})$")

        fun normalizeTime(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            val match = TIME_REGEX.matchEntire(raw.trim()) ?: return ""
            val h = match.groupValues[1].toIntOrNull() ?: return ""
            val m = match.groupValues[2].toIntOrNull() ?: return ""
            if (h !in 0..23 || m !in 0..59) return ""
            return String.format(Locale.US, "%02d:%02d", h, m)
        }

        fun normalizeDate(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            try {
                return LocalDate.parse(trimmed).toString()
            } catch (_: Exception) {
                // try slash formats returned by Google Sheets locale formatting
            }
            SLASH_YMD.matchEntire(trimmed)?.let { m ->
                val cand = String.format(
                    Locale.US, "%04d-%02d-%02d",
                    m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()
                )
                return try { LocalDate.parse(cand).toString() } catch (_: Exception) { null }
            }
            SLASH_MDY.matchEntire(trimmed)?.let { m ->
                val cand = String.format(
                    Locale.US, "%04d-%02d-%02d",
                    m.groupValues[3].toInt(), m.groupValues[1].toInt(), m.groupValues[2].toInt()
                )
                return try { LocalDate.parse(cand).toString() } catch (_: Exception) { null }
            }
            return null
        }

        fun isValidDate(raw: String?): Boolean = normalizeDate(raw) != null

        private fun splitRecurrenceUntil(raw: String?): Pair<String, String?> {
            if (raw.isNullOrBlank()) return Pair("", null)
            val trimmed = raw.trim()
            val match = UNTIL_REC_REGEX.matchEntire(trimmed)
            return if (match != null) {
                Pair(match.groupValues[1].trim(), normalizeDate(match.groupValues[2]))
            } else {
                Pair(trimmed, null)
            }
        }

        private fun normalizeBaseRecurrence(raw: String?): String {
            val s = raw?.trim()?.lowercase(Locale.US) ?: ""
            if (s in VALID_RECURRENCES) return s
            if (s.startsWith("days:")) {
                val selected = s.substring(5)
                    .split(",")
                    .map { it.trim() }
                    .filter { it in WEEKDAY_ORDER }
                    .toSet()
                if (selected.isEmpty()) return ""
                val canonical = WEEKDAY_ORDER.filter { it in selected }
                return "days:${canonical.joinToString(",")}"
            }
            CUSTOM_REC_REGEX.matchEntire(s)?.let { m ->
                val n = m.groupValues[1].toIntOrNull() ?: return ""
                if (n !in 1..99) return ""
                val unit = m.groupValues[2]
                val spec = m.groupValues[3]
                return when (unit) {
                    "d" -> if (n == 1) "daily" else "every:${n}d"
                    "w" -> {
                        val selected = if (spec.isEmpty()) emptySet() else spec.split(",")
                            .map { it.trim() }.filter { it in WEEKDAY_ORDER }.toSet()
                        val canonical = WEEKDAY_ORDER.filter { it in selected }
                        when {
                            n == 1 && canonical.isEmpty() -> "weekly"
                            n == 1 && selected == setOf("mon", "tue", "wed", "thu", "fri") -> "weekdays"
                            n == 1 && selected.size == 7 -> "daily"
                            n == 1 -> "days:${canonical.joinToString(",")}"
                            canonical.isEmpty() -> "every:${n}w"
                            else -> "every:${n}w:${canonical.joinToString(",")}"
                        }
                    }
                    "m" -> {
                        if (spec.isEmpty()) return if (n == 1) "monthly" else "every:${n}m"
                        val dom = spec.toIntOrNull()
                        if (dom != null && dom in 1..31) return "every:${n}m:$dom"
                        val nthM = NTH_WD_REGEX.matchEntire(spec) ?: return ""
                        "every:${n}m:${nthM.groupValues[1]}${nthM.groupValues[2]}"
                    }
                    "y" -> if (n == 1) "yearly" else "every:${n}y"
                    else -> ""
                }
            }
            return ""
        }

        fun normalizeRecurrence(raw: String?): String {
            val (baseRaw, untilIso) = splitRecurrenceUntil(raw)
            val base = normalizeBaseRecurrence(baseRaw)
            if (base.isEmpty()) return ""
            return if (untilIso != null) "$base|until:$untilIso" else base
        }

        fun normalizeTags(raw: List<String>?): List<String> {
            if (raw.isNullOrEmpty()) return emptyList()
            val out = LinkedHashSet<String>()
            for (item in raw) {
                val clean = item.trim().trimStart('#').replace(",", "").trim()
                if (clean.isNotEmpty()) out.add(clean)
            }
            return out.toList()
        }

        fun parseTagsCsv(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return normalizeTags(raw.split(","))
        }

        fun parseCompletedDatesCsv(raw: String?): Set<String> {
            if (raw.isNullOrBlank()) return emptySet()
            return raw.split(",").mapNotNull { normalizeDate(it) }.toSet()
        }

        private fun parseBool(raw: String?): Boolean {
            val s = raw?.trim()?.lowercase(Locale.US) ?: return false
            return s in setOf("true", "1", "yes", "y", "x")
        }

        private fun dayOfWeekKey(date: LocalDate): String {
            return when (date.dayOfWeek.value) {
                7 -> "sun"
                1 -> "mon"
                2 -> "tue"
                3 -> "wed"
                4 -> "thu"
                5 -> "fri"
                6 -> "sat"
                else -> ""
            }
        }

        private fun weekdaySunZero(date: LocalDate): Int =
            if (date.dayOfWeek.value == 7) 0 else date.dayOfWeek.value

        private fun nthWeekdayDayOfMonth(year: Int, month: Int, nth: Int, wdKey: String): Int? {
            val wdIdx = WEEKDAY_ORDER.indexOf(wdKey)
            if (wdIdx < 0) return null
            val dim = YearMonth.of(year, month).lengthOfMonth()
            return if (nth == -1) {
                val lastWd = weekdaySunZero(LocalDate.of(year, month, dim))
                dim - ((lastWd - wdIdx + 7) % 7)
            } else if (nth in 1..5) {
                val firstWd = weekdaySunZero(LocalDate.of(year, month, 1))
                val firstMatch = 1 + ((wdIdx - firstWd + 7) % 7)
                val dom = firstMatch + (nth - 1) * 7
                if (dom <= dim) dom else null
            } else {
                null
            }
        }

        fun recurrenceMatches(startIso: String, recurrence: String, targetIso: String): Boolean {
            val (rec, untilIso) = splitRecurrenceUntil(normalizeRecurrence(recurrence))
            val start = try { LocalDate.parse(startIso) } catch (_: Exception) { return false }
            val target = try { LocalDate.parse(targetIso) } catch (_: Exception) { return false }
            if (rec.isEmpty()) return start == target
            if (target.isBefore(start)) return false
            if (untilIso != null) {
                val until = try { LocalDate.parse(untilIso) } catch (_: Exception) { null }
                if (until != null && target.isAfter(until)) return false
            }
            if (rec.startsWith("days:")) {
                val allowed = rec.substring(5).split(",").toSet()
                return dayOfWeekKey(target) in allowed
            }
            CUSTOM_REC_REGEX.matchEntire(rec)?.let { m ->
                val n = m.groupValues[1].toIntOrNull() ?: return false
                val unit = m.groupValues[2]
                val spec = m.groupValues[3]
                return when (unit) {
                    "d" -> {
                        val days = target.toEpochDay() - start.toEpochDay()
                        days >= 0 && (days % n == 0L)
                    }
                    "w" -> {
                        val startSun = start.toEpochDay() - weekdaySunZero(start)
                        val targetSun = target.toEpochDay() - weekdaySunZero(target)
                        val weeksApart = (targetSun - startSun) / 7L
                        if (weeksApart < 0 || weeksApart % n != 0L) return false
                        if (spec.isEmpty()) {
                            target.dayOfWeek == start.dayOfWeek
                        } else {
                            dayOfWeekKey(target) in spec.split(",").toSet()
                        }
                    }
                    "m" -> {
                        val monthsApart = (target.year - start.year) * 12 + (target.monthValue - start.monthValue)
                        if (monthsApart < 0 || monthsApart % n != 0) return false
                        val dim = YearMonth.of(target.year, target.monthValue).lengthOfMonth()
                        val dom = spec.toIntOrNull()
                        if (spec.isEmpty()) {
                            target.dayOfMonth == min(start.dayOfMonth, dim)
                        } else if (dom != null) {
                            target.dayOfMonth == min(dom, dim)
                        } else {
                            val nthM = NTH_WD_REGEX.matchEntire(spec) ?: return false
                            val nthVal = nthM.groupValues[1].toInt()
                            val wdKey = nthM.groupValues[2]
                            target.dayOfMonth == nthWeekdayDayOfMonth(target.year, target.monthValue, nthVal, wdKey)
                        }
                    }
                    "y" -> {
                        val yearsApart = target.year - start.year
                        if (yearsApart < 0 || yearsApart % n != 0) return false
                        val dim = YearMonth.of(target.year, target.monthValue).lengthOfMonth()
                        target.monthValue == start.monthValue && target.dayOfMonth == min(start.dayOfMonth, dim)
                    }
                    else -> false
                }
            }
            return when (rec) {
                "daily" -> true
                "weekdays" -> target.dayOfWeek.value in 1..5
                "weekly" -> target.dayOfWeek == start.dayOfWeek
                "monthly" -> {
                    val maxDay = YearMonth.of(target.year, target.monthValue).lengthOfMonth()
                    target.dayOfMonth == min(start.dayOfMonth, maxDay)
                }
                "yearly" -> {
                    val maxDay = YearMonth.of(target.year, target.monthValue).lengthOfMonth()
                    target.monthValue == start.monthValue &&
                        target.dayOfMonth == min(start.dayOfMonth, maxDay)
                }
                else -> false
            }
        }

        fun fromJson(obj: JSONObject): Entry {
            val type = EntryType.fromString(obj.optString("type"))
            val safeDate = normalizeDate(obj.optString("date")) ?: LocalDate.now().toString()
            val now = Instant.now().toString()
            val rawId = obj.optString("id").trim()
            val created = obj.optString("createdAt").ifBlank { now }
            val updated = obj.optString("updatedAt").ifBlank { created }
            val rec = if (type == EntryType.TASK || type == EntryType.EVENT) {
                normalizeRecurrence(obj.optString("recurrence"))
            } else {
                ""
            }

            val tagsList = mutableListOf<String>()
            val tagsArr = obj.optJSONArray("tags")
            if (tagsArr != null) {
                for (i in 0 until tagsArr.length()) {
                    tagsList.add(tagsArr.optString(i, ""))
                }
            }

            val compDates = mutableSetOf<String>()
            val compArr = obj.optJSONArray("completedDates")
            if (compArr != null) {
                for (i in 0 until compArr.length()) {
                    normalizeDate(compArr.optString(i, ""))?.let { compDates.add(it) }
                }
            }

            return Entry(
                id = rawId.ifEmpty { UUID.randomUUID().toString() },
                type = type,
                date = safeDate,
                time = if (type == EntryType.EVENT) normalizeTime(obj.optString("time")) else "",
                order = obj.optDouble("order", 0.0).let { if (it.isNaN()) 0.0 else it },
                text = obj.optString("text", ""),
                completed = if (type == EntryType.TASK && rec.isEmpty()) obj.optBoolean("completed", false) else false,
                createdAt = created,
                updatedAt = updated,
                tags = normalizeTags(tagsList),
                recurrence = rec,
                completedDates = if (type == EntryType.TASK && rec.isNotEmpty()) compDates else emptySet()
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

        private fun normalizeHeader(cell: String): String =
            cell.trim().lowercase(Locale.US).replace(Regex("[\\s-]+"), "_")

        fun isHeaderRow(row: List<String>): Boolean {
            val names = row.map { normalizeHeader(it) }.toSet()
            return "date" in names && "text" in names && "type" in names
        }

        private fun buildHeaderIndex(headers: List<String>): Map<String, Int> {
            val map = HashMap<String, Int>()
            headers.forEachIndexed { idx, h ->
                val norm = normalizeHeader(h)
                if (norm.isNotEmpty()) map[norm] = idx
            }
            return map
        }

        fun fromSheetRow(
            row: List<String>,
            rowIdx: Int = 0,
            headerIdx: Map<String, Int> = buildHeaderIndex(SHEET_HEADERS)
        ): Entry? {
            fun col(name: String): String {
                val idx = headerIdx[name] ?: return ""
                return if (idx < row.size) row[idx] else ""
            }

            val id = col("id").trim()
            val typeStr = col("type").trim()
            val dateStr = col("date").trim()
            val timeStr = col("time").trim()
            val orderStr = col("order").trim()
            val textStr = col("text")
            val completedStr = col("completed").trim()
            val tagsStr = col("tags")
            val recurrenceStr = col("recurrence").trim()
            val completedDatesStr = col("completed_dates")
            val createdStr = col("created_at").trim()
            val updatedStr = col("updated_at").trim()

            if (id.isEmpty() && typeStr.isEmpty() && dateStr.isEmpty() && textStr.isBlank()) {
                return null
            }

            val type = EntryType.fromString(typeStr)
            val now = Instant.now().toString()
            val created = createdStr.ifEmpty { now }
            val updated = updatedStr.ifEmpty { created }
            val rec = if (type == EntryType.TASK || type == EntryType.EVENT) {
                normalizeRecurrence(recurrenceStr)
            } else {
                ""
            }

            return Entry(
                id = id.ifEmpty { "row-$rowIdx-${UUID.randomUUID()}" },
                type = type,
                date = normalizeDate(dateStr) ?: LocalDate.now().toString(),
                time = if (type == EntryType.EVENT) normalizeTime(timeStr) else "",
                order = orderStr.toDoubleOrNull() ?: 0.0,
                text = textStr,
                completed = if (type == EntryType.TASK && rec.isEmpty()) parseBool(completedStr) else false,
                createdAt = created,
                updatedAt = updated,
                tags = parseTagsCsv(tagsStr),
                recurrence = rec,
                completedDates = if (type == EntryType.TASK && rec.isNotEmpty()) parseCompletedDatesCsv(completedDatesStr) else emptySet()
            )
        }

        fun rowsToEntries(rows: List<List<String>>): List<Entry> {
            if (rows.isEmpty()) return emptyList()
            val firstRow = rows.first()
            val hasHeader = isHeaderRow(firstRow)
            val headerIdx = if (hasHeader) {
                buildHeaderIndex(firstRow)
            } else {
                val secondCol = firstRow.getOrNull(1)?.trim()?.lowercase(Locale.US) ?: ""
                if (secondCol in setOf("event", "observation", "task")) {
                    buildHeaderIndex(LEGACY_SHEET_HEADERS)
                } else {
                    buildHeaderIndex(SHEET_HEADERS)
                }
            }
            val dataRows = if (hasHeader) rows.drop(1) else rows
            return sortEntries(
                dataRows.mapIndexedNotNull { idx, r -> fromSheetRow(r, idx, headerIdx) }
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
                    { it.order },
                    { it.type.sortRank },
                    { if (it.type == EntryType.EVENT) it.time.ifBlank { "99:99" } else "" },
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
            val normDate = normalizeDate(targetDate) ?: return entries
            val target = entries.firstOrNull { it.id == entryId } ?: return entries
            if (target.date == normDate) return entries

            val existing = entries.filter { it.date == normDate }
            val nextOrder = if (existing.isEmpty()) 0.0 else existing.maxOf { it.order } + 1.0

            return sortEntries(
                entries.map { e ->
                    if (e.id == entryId) {
                        e.copy(date = normDate, order = nextOrder, updatedAt = now)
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
                    Entry("demo-yest-event", EntryType.EVENT, d(-1), "10:30", 0.0, "Coffee with Maya at Stumptown", false, now, now, listOf("social")),
                    Entry("demo-yest-obs-1", EntryType.OBSERVATION, d(-1), "", 1.0, "Walked around the lake before sunset.", false, now, now, listOf("outdoors")),
                    Entry("demo-today-event-1", EntryType.EVENT, d(0), "09:30", 0.0, "Team sync & sprint planning", false, now, now, listOf("work")),
                    Entry("demo-today-event-2", EntryType.EVENT, d(0), "17:00", 1.0, "Dentist appointment — Dr. Patel", false, now, now, listOf("health")),
                    Entry("demo-today-task-1", EntryType.TASK, d(0), "", 2.0, "Review quarterly budget spreadsheet", false, now, now, listOf("finance")),
                    Entry("demo-today-task-rec", EntryType.TASK, d(-1), "", 3.0, "Take daily vitamins", false, now, now, listOf("health"), "daily", setOf(d(-1))),
                    Entry("demo-today-task-2", EntryType.TASK, d(0), "", 4.0, "Water the indoor plants", true, now, now, listOf("home")),
                    Entry("demo-today-obs-1", EntryType.OBSERVATION, d(0), "", 5.0, "Morning espresso hit the spot.", false, now, now, listOf("journal")),
                    Entry("demo-tom-event", EntryType.EVENT, d(1), "12:00", 0.0, "Lunch with Alex", false, now, now, listOf("social")),
                    Entry("demo-tom-task", EntryType.TASK, d(1), "", 1.0, "Send flight confirmation to parents", false, now, now, listOf("travel"))
                )
            )
        }
    }
}
