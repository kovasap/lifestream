package com.lifestream.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlin.math.floor

/**
 * A single Habit Stack rule: "After/Before I <trigger>, I should <action 1>, <action 2>..."
 * Stored in the separate "Habit Stacks" Google Sheet tab.
 */
data class HabitStack(
    val id: String,
    val timing: String = "after",
    val trigger: String = "",
    val actions: List<String> = listOf(""),
    val order: Double = 0.0,
    val createdAt: String = Instant.now().toString(),
    val updatedAt: String = createdAt
) {
    fun toJson(): JSONObject {
        val actsArr = JSONArray()
        (if (actions.isNotEmpty()) actions else listOf("")).forEach { actsArr.put(it) }
        return JSONObject().apply {
            put("id", id)
            put("timing", normalizeTiming(timing))
            put("trigger", trigger)
            put("actions", actsArr)
            put("order", order)
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
        }
    }

    fun toSheetRow(): List<String> {
        val orderStr = if (order == floor(order)) order.toLong().toString() else order.toString()
        return listOf(
            trigger,
            formatActions(actions),
            orderStr,
            id,
            createdAt,
            updatedAt,
            normalizeTiming(timing)
        )
    }

    companion object {
        val SHEET_HEADERS = listOf(
            "trigger", "actions", "order", "id", "created_at", "updated_at", "timing"
        )

        fun normalizeTiming(raw: String?): String =
            if (raw?.trim()?.lowercase(Locale.US) == "before") "before" else "after"

        private val ACTION_SPLIT_REGEX = Regex("\\r?\\n|\\s*→\\s*|\\s*->\\s*")

        fun parseActions(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(ACTION_SPLIT_REGEX)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }

        fun formatActions(actions: List<String>): String =
            actions.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" → ")

        fun sortHabits(habits: List<HabitStack>): List<HabitStack> =
            habits.sortedWith(compareBy<HabitStack>({ it.order }, { it.createdAt }, { it.id }))

        fun fromJson(obj: JSONObject): HabitStack {
            val now = Instant.now().toString()
            val rawId = obj.optString("id").trim()
            val created = obj.optString("createdAt").ifBlank { now }
            val updated = obj.optString("updatedAt").ifBlank { created }
            val acts = mutableListOf<String>()
            val arr = obj.optJSONArray("actions")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    acts.add(arr.optString(i, ""))
                }
            }
            return HabitStack(
                id = rawId.ifEmpty { UUID.randomUUID().toString() },
                timing = normalizeTiming(obj.optString("timing", "after")),
                trigger = obj.optString("trigger", ""),
                actions = if (acts.isNotEmpty()) acts else listOf(""),
                order = obj.optDouble("order", 0.0).let { if (it.isNaN()) 0.0 else it },
                createdAt = created,
                updatedAt = updated
            )
        }

        fun listToJson(habits: List<HabitStack>): String {
            val arr = JSONArray()
            sortHabits(habits).forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun listFromJson(jsonStr: String?): List<HabitStack> {
            if (jsonStr.isNullOrBlank()) return emptyList()
            val arr = JSONArray(jsonStr)
            val result = ArrayList<HabitStack>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                result.add(fromJson(obj))
            }
            return sortHabits(result)
        }

        private fun normalizeHeader(cell: String): String =
            cell.trim().lowercase(Locale.US).replace(Regex("[\\s-]+"), "_")

        fun isHeaderRow(row: List<String>): Boolean {
            val names = row.map { normalizeHeader(it) }.toSet()
            return "trigger" in names && "actions" in names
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
        ): HabitStack? {
            fun col(name: String): String {
                val idx = headerIdx[name] ?: return ""
                return if (idx < row.size) row[idx] else ""
            }
            val id = col("id").trim()
            val timing = normalizeTiming(col("timing"))
            val trigger = col("trigger")
            val actionsStr = col("actions")
            val orderStr = col("order").trim()
            val createdStr = col("created_at").trim()
            val updatedStr = col("updated_at").trim()

            if (id.isEmpty() && trigger.isBlank() && actionsStr.isBlank()) return null

            val now = Instant.now().toString()
            val created = createdStr.ifEmpty { now }
            val updated = updatedStr.ifEmpty { created }
            val acts = parseActions(actionsStr)

            return HabitStack(
                id = id.ifEmpty { "habit-row-$rowIdx-${UUID.randomUUID()}" },
                timing = timing,
                trigger = trigger,
                actions = if (acts.isNotEmpty()) acts else listOf(""),
                order = orderStr.toDoubleOrNull() ?: rowIdx.toDouble(),
                createdAt = created,
                updatedAt = updated
            )
        }

        fun rowsToHabits(rows: List<List<String>>): List<HabitStack> {
            if (rows.isEmpty()) return emptyList()
            val firstRow = rows.first()
            val hasHeader = isHeaderRow(firstRow)
            val headerIdx = if (hasHeader) buildHeaderIndex(firstRow) else buildHeaderIndex(SHEET_HEADERS)
            val dataRows = if (hasHeader) rows.drop(1) else rows
            val result = ArrayList<HabitStack>(dataRows.size)
            dataRows.forEachIndexed { idx, r ->
                fromSheetRow(r, idx, headerIdx)?.let { result.add(it) }
            }
            return sortHabits(result)
        }

        fun habitsToRows(habits: List<HabitStack>): List<List<String>> {
            val out = ArrayList<List<String>>(habits.size + 1)
            out.add(SHEET_HEADERS)
            sortHabits(habits).forEach { out.add(it.toSheetRow()) }
            return out
        }

        fun sampleDemoHabits(): List<HabitStack> {
            val now = Instant.now().toString()
            return listOf(
                HabitStack(
                    id = "demo-habit-1",
                    timing = "after",
                    trigger = "pour my morning coffee",
                    actions = listOf("drink a glass of water", "review today's tasks"),
                    order = 0.0,
                    createdAt = now
                ),
                HabitStack(
                    id = "demo-habit-2",
                    timing = "before",
                    trigger = "close my laptop for the day",
                    actions = listOf("tidy my desk", "lay out workout clothes", "write one observation"),
                    order = 1.0,
                    createdAt = now
                )
            )
        }
    }
}
