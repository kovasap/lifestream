package com.lifestream.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlin.math.floor

enum class IdeaSize(val wireName: String, val shortLabel: String, val displayLabel: String) {
    SMALL("small", "S", "Small"),
    MEDIUM("medium", "M", "Medium"),
    LARGE("large", "L", "Large"),
    XL("XL", "XL", "XL");

    companion object {
        fun fromString(raw: String?): IdeaSize {
            return when (raw?.trim()?.lowercase(Locale.US)) {
                "s", "small" -> SMALL
                "m", "medium", "med" -> MEDIUM
                "l", "large", "lg" -> LARGE
                "xl", "x-large", "xlarge", "extra-large", "extra large" -> XL
                else -> MEDIUM
            }
        }
    }
}

data class Idea(
    val id: String,
    val text: String = "",
    val size: IdeaSize = IdeaSize.MEDIUM,
    val tags: List<String> = emptyList(),
    val order: Double = 0.0,
    val createdAt: String = Instant.now().toString(),
    val updatedAt: String = createdAt,
    val completed: Boolean = false,
    val iceboxed: Boolean = false
) {
    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("text", text)
            put("size", size.wireName)
            put("tags", JSONArray(Entry.normalizeTags(tags)))
            put("order", order)
            put("completed", completed)
            put("iceboxed", iceboxed)
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
        }
    }

    fun toSheetRow(): List<String> {
        val orderStr = if (order == floor(order)) order.toLong().toString() else order.toString()
        return listOf(
            text,
            size.wireName,
            Entry.normalizeTags(tags).joinToString(", "),
            orderStr,
            id,
            createdAt,
            updatedAt,
            if (completed) "TRUE" else "FALSE",
            if (iceboxed) "TRUE" else "FALSE"
        )
    }

    companion object {
        val SHEET_HEADERS = listOf(
            "text", "size", "tags", "order", "id", "created_at", "updated_at", "completed", "iceboxed"
        )

        fun fromJson(obj: JSONObject): Idea {
            val now = Instant.now().toString()
            val rawId = obj.optString("id").trim()
            val created = obj.optString("createdAt").ifBlank { now }
            val updated = obj.optString("updatedAt").ifBlank { created }

            val tagsList = mutableListOf<String>()
            val tagsArr = obj.optJSONArray("tags")
            if (tagsArr != null) {
                for (i in 0 until tagsArr.length()) {
                    tagsList.add(tagsArr.optString(i, ""))
                }
            }

            return Idea(
                id = rawId.ifEmpty { "idea-${UUID.randomUUID()}" },
                text = obj.optString("text", ""),
                size = IdeaSize.fromString(obj.optString("size")),
                tags = Entry.normalizeTags(tagsList),
                order = obj.optDouble("order", 0.0).let { if (it.isNaN()) 0.0 else it },
                createdAt = created,
                updatedAt = updated,
                completed = obj.optBoolean("completed", false),
                iceboxed = obj.optBoolean("iceboxed", false)
            )
        }

        fun listToJson(ideas: List<Idea>): String {
            val arr = JSONArray()
            sortIdeas(ideas).forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun listFromJson(jsonStr: String?): List<Idea> {
            if (jsonStr.isNullOrBlank()) return emptyList()
            val arr = JSONArray(jsonStr)
            val result = ArrayList<Idea>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                result.add(fromJson(obj))
            }
            return sortIdeas(result)
        }

        private fun normalizeHeader(cell: String): String =
            cell.trim().lowercase(Locale.US).replace(Regex("[\\s-]+"), "_")

        fun isHeaderRow(row: List<String>): Boolean {
            val names = row.map { normalizeHeader(it) }.toSet()
            return "text" in names && ("size" in names || "order" in names)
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
        ): Idea? {
            fun col(name: String): String {
                val idx = headerIdx[name] ?: return ""
                return if (idx < row.size) row[idx] else ""
            }

            val id = col("id").trim()
            val textStr = col("text")
            val sizeStr = col("size").trim()
            val tagsStr = col("tags")
            val orderStr = col("order").trim()
            val createdStr = col("created_at").trim()
            val updatedStr = col("updated_at").trim()
            val completedStr = col("completed").trim().lowercase(Locale.US)
            val iceboxedStr = col("iceboxed").trim().lowercase(Locale.US)

            if (id.isEmpty() && textStr.isBlank() && sizeStr.isEmpty()) {
                return null
            }

            val now = Instant.now().toString()
            val created = createdStr.ifEmpty { now }
            val updated = updatedStr.ifEmpty { created }

            return Idea(
                id = id.ifEmpty { "idea-row-$rowIdx-${UUID.randomUUID()}" },
                text = textStr,
                size = IdeaSize.fromString(sizeStr),
                tags = Entry.parseTagsCsv(tagsStr),
                order = orderStr.toDoubleOrNull() ?: rowIdx.toDouble(),
                createdAt = created,
                updatedAt = updated,
                completed = completedStr in setOf("true", "1", "yes", "x", "done"),
                iceboxed = iceboxedStr in setOf("true", "1", "yes", "x", "icebox")
            )
        }

        fun rowsToIdeas(rows: List<List<String>>): List<Idea> {
            if (rows.isEmpty()) return emptyList()
            val firstRow = rows.first()
            val hasHeader = isHeaderRow(firstRow)
            val headerIdx = if (hasHeader) {
                buildHeaderIndex(firstRow)
            } else {
                buildHeaderIndex(SHEET_HEADERS)
            }
            val dataRows = if (hasHeader) rows.drop(1) else rows
            return sortIdeas(
                dataRows.mapIndexedNotNull { idx, r -> fromSheetRow(r, idx, headerIdx) }
            )
        }

        fun ideasToRows(ideas: List<Idea>): List<List<String>> {
            val out = ArrayList<List<String>>(ideas.size + 1)
            out.add(SHEET_HEADERS)
            sortIdeas(ideas).forEach { out.add(it.toSheetRow()) }
            return out
        }

        fun sortIdeas(ideas: List<Idea>): List<Idea> {
            return ideas.sortedWith(
                compareBy<Idea>(
                    { it.order },
                    { it.createdAt },
                    { it.id }
                )
            )
        }

        fun sampleDemoIdeas(): List<Idea> {
            val now = Instant.now().toString()
            return sortIdeas(
                listOf(
                    Idea("demo-idea-xl", "Build a cedar-strip kayak from scratch in the garage", IdeaSize.XL, listOf("craft", "outdoors"), 0.0, now, now),
                    Idea("demo-idea-large", "Design and publish an interactive personal atlas of favorite hikes", IdeaSize.LARGE, listOf("outdoors", "creative"), 1.0, now, now),
                    Idea("demo-idea-med", "Learn to roast espresso beans at home and dial in a house blend", IdeaSize.MEDIUM, listOf("cooking"), 2.0, now, now),
                    Idea("demo-idea-small", "Organize old film scans into a printed year-in-review zine", IdeaSize.SMALL, listOf("creative"), 3.0, now, now)
                )
            )
        }
    }
}
