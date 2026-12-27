package com.lifestream.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class GoogleApiException(
    message: String,
    val statusCode: Int,
    val unauthorized: Boolean = statusCode == 401
) : Exception(message)

data class LoadedSheet(
    val spreadsheetId: String,
    val sheetTitle: String,
    val entries: List<Entry>,
    val rowCount: Int,
    val ideasSheetTitle: String = "Aspirational",
    val ideas: List<Idea> = emptyList(),
    val ideasRowCount: Int = 1,
    val habitsSheetTitle: String = "Habit Stacks",
    val habits: List<HabitStack> = emptyList(),
    val habitsRowCount: Int = 1,
    val settingsSheetTitle: String = "Settings",
    val settings: Map<String, Pair<String, String>> = emptyMap(),
    val settingsRowCount: Int = 1,
    val created: Boolean
)

/**
 * Direct REST client for Google Drive API v3, Google Sheets API v4 (using `drive.file`),
 * and optional on-demand Google Tasks API v1 import (`tasks.readonly`).
 * Shares the exact same "Lifestream" sheet schema and column styling as the web app.
 */
object GoogleSheetsClient {
    private const val SPREADSHEET_NAME = "Lifestream"
    private const val DEFAULT_SHEET_TITLE = "Entries"
    private const val LAST_COL = "L"
    private const val DEFAULT_IDEAS_SHEET_TITLE = "Aspirational"
    private const val IDEAS_LAST_COL = "I"
    private const val DEFAULT_HABITS_SHEET_TITLE = "Habit Stacks"
    private const val HABITS_LAST_COL = "G"
    private const val DEFAULT_SETTINGS_SHEET_TITLE = "Settings"
    private const val SETTINGS_LAST_COL = "C"
    private val SETTINGS_HEADERS = listOf("key", "value", "updated_at")

    private fun enc(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun a1Range(sheetTitle: String, rangeSpec: String): String {
        val escaped = sheetTitle.replace("'", "''")
        return "'$escaped'!$rangeSpec"
    }

    private fun safeUserEnteredText(raw: String): String {
        return if (raw.isNotEmpty() && raw[0] in charArrayOf('=', '+', '-', '@')) "'$raw" else raw
    }

    private fun requestJson(
        accessToken: String,
        urlString: String,
        method: String = "GET",
        body: JSONObject? = null
    ): JSONObject {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $accessToken")
            if (body != null) {
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                doOutput = true
            }
        }
        try {
            if (body != null) {
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                    writer.write(body.toString())
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).readText()
            } ?: ""

            val json = if (text.isNotBlank()) {
                try {
                    JSONObject(text)
                } catch (_: Exception) {
                    JSONObject()
                }
            } else {
                JSONObject()
            }

            if (code !in 200..299) {
                val msg = json.optJSONObject("error")?.optString("message")
                    ?.takeIf { it.isNotBlank() }
                    ?: "Google API request failed (HTTP $code)"
                throw GoogleApiException(msg, code)
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    private fun rowsToJsonArray(
        rows: List<List<String>>,
        escapeUserEntered: Boolean = false,
        escapeCols: Set<Int> = setOf(1, 5),
        plainTextCols: Set<Int> = emptySet()
    ): JSONArray {
        val outer = JSONArray()
        rows.forEachIndexed { rowIdx, row ->
            val inner = JSONArray()
            row.forEachIndexed { colIdx, cell ->
                val v = when {
                    escapeUserEntered && rowIdx > 0 && colIdx in plainTextCols && cell.isNotBlank() ->
                        "'$cell"
                    escapeUserEntered && rowIdx > 0 && colIdx in escapeCols ->
                        safeUserEnteredText(cell)
                    else -> cell
                }
                inner.put(v)
            }
            outer.put(inner)
        }
        return outer
    }

    private fun jsonArrayToRows(arr: JSONArray?): List<List<String>> {
        if (arr == null) return emptyList()
        val out = ArrayList<List<String>>(arr.length())
        for (i in 0 until arr.length()) {
            val rowArr = arr.optJSONArray(i) ?: continue
            val row = ArrayList<String>(rowArr.length())
            for (j in 0 until rowArr.length()) {
                row.add(rowArr.optString(j, ""))
            }
            out.add(row)
        }
        return out
    }

    private fun colWidthReq(sheetId: Int, colIdx: Int, px: Int): JSONObject {
        return JSONObject().put(
            "updateDimensionProperties",
            JSONObject()
                .put(
                    "range",
                    JSONObject()
                        .put("sheetId", sheetId)
                        .put("dimension", "COLUMNS")
                        .put("startIndex", colIdx)
                        .put("endIndex", colIdx + 1)
                )
                .put("properties", JSONObject().put("pixelSize", px))
                .put("fields", "pixelSize")
        )
    }

    private fun gridRange(sheetId: Int, r1: Int, r2: Int?, c1: Int, c2: Int): JSONObject {
        return JSONObject().apply {
            put("sheetId", sheetId)
            put("startRowIndex", r1)
            if (r2 != null) put("endRowIndex", r2)
            put("startColumnIndex", c1)
            put("endColumnIndex", c2)
        }
    }

    private fun applySheetStyling(accessToken: String, spreadsheetId: String, sheetId: Int?) {
        if (sheetId == null) return
        val requests = JSONArray()

        // Freeze header row
        requests.put(
            JSONObject().put(
                "updateSheetProperties",
                JSONObject()
                    .put(
                        "properties",
                        JSONObject()
                            .put("sheetId", sheetId)
                            .put("gridProperties", JSONObject().put("frozenRowCount", 1))
                    )
                    .put("fields", "gridProperties.frozenRowCount")
            )
        )

        // Header styling
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 0, 1, 0, 12))
                    .put(
                        "cell",
                        JSONObject().put(
                            "userEnteredFormat",
                            JSONObject()
                                .put("backgroundColor", JSONObject().put("red", 0.945).put("green", 0.961).put("blue", 0.976))
                                .put(
                                    "textFormat",
                                    JSONObject()
                                        .put("bold", true)
                                        .put("fontSize", 10)
                                        .put("foregroundColor", JSONObject().put("red", 0.11).put("green", 0.098).put("blue", 0.09))
                                )
                                .put("verticalAlignment", "MIDDLE")
                        )
                    )
                    .put("fields", "userEnteredFormat(backgroundColor,textFormat,verticalAlignment)")
            )
        )

        // Top vertical alignment on data rows
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 0, 12))
                    .put("cell", JSONObject().put("userEnteredFormat", JSONObject().put("verticalAlignment", "TOP")))
                    .put("fields", "userEnteredFormat.verticalAlignment")
            )
        )

        // Date format on Col A (date)
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 0, 1))
                    .put(
                        "cell",
                        JSONObject().put(
                            "userEnteredFormat",
                            JSONObject().put("numberFormat", JSONObject().put("type", "DATE").put("pattern", "yyyy-mm-dd"))
                        )
                    )
                    .put("fields", "userEnteredFormat.numberFormat")
            )
        )

        // Wrap text on Col B (text) & Col F (tags)
        for (col in listOf(1, 5)) {
            requests.put(
                JSONObject().put(
                    "repeatCell",
                    JSONObject()
                        .put("range", gridRange(sheetId, 1, null, col, col + 1))
                        .put("cell", JSONObject().put("userEnteredFormat", JSONObject().put("wrapStrategy", "WRAP")))
                        .put("fields", "userEnteredFormat.wrapStrategy")
                )
            )
        }

        // Center align Col C (completed)
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 2, 3))
                    .put("cell", JSONObject().put("userEnteredFormat", JSONObject().put("horizontalAlignment", "CENTER")))
                    .put("fields", "userEnteredFormat.horizontalAlignment")
            )
        )

        // Dropdown validation on Col D (type)
        val typeVals = JSONArray().apply {
            listOf("event", "observation", "task").forEach { put(JSONObject().put("userEnteredValue", it)) }
        }
        requests.put(
            JSONObject().put(
                "setDataValidation",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 3, 4))
                    .put(
                        "rule",
                        JSONObject()
                            .put("condition", JSONObject().put("type", "ONE_OF_LIST").put("values", typeVals))
                            .put("showCustomUi", true)
                            .put("strict", false)
                    )
            )
        )

        // Time format on Col E (time)
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 4, 5))
                    .put(
                        "cell",
                        JSONObject().put(
                            "userEnteredFormat",
                            JSONObject().put("numberFormat", JSONObject().put("type", "TIME").put("pattern", "hh:mm"))
                        )
                    )
                    .put("fields", "userEnteredFormat.numberFormat")
            )
        )

        // Dropdown validation on Col G (recurrence)
        val recVals = JSONArray().apply {
            listOf("daily", "weekdays", "weekly", "monthly", "yearly").forEach {
                put(JSONObject().put("userEnteredValue", it))
            }
        }
        requests.put(
            JSONObject().put(
                "setDataValidation",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 6, 7))
                    .put(
                        "rule",
                        JSONObject()
                            .put("condition", JSONObject().put("type", "ONE_OF_LIST").put("values", recVals))
                            .put("showCustomUi", true)
                            .put("strict", false)
                    )
            )
        )

        // Muted text on metadata columns H..L
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 7, 12))
                    .put(
                        "cell",
                        JSONObject().put(
                            "userEnteredFormat",
                            JSONObject().put(
                                "textFormat",
                                JSONObject()
                                    .put("fontSize", 9)
                                    .put("foregroundColor", JSONObject().put("red", 0.45).put("green", 0.43).put("blue", 0.41))
                            )
                        )
                    )
                    .put("fields", "userEnteredFormat.textFormat")
            )
        )

        // Column widths
        val widths = listOf(115, 420, 95, 125, 85, 180, 120, 150, 70, 180, 165, 165)
        widths.forEachIndexed { idx, px -> requests.put(colWidthReq(sheetId, idx, px)) }

        try {
            val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}:batchUpdate"
            requestJson(accessToken, url, "POST", JSONObject().put("requests", requests))
        } catch (_: Exception) {
            // Styling is best-effort and shouldn't block data loading
        }
    }

    private fun writeHeaderRow(accessToken: String, spreadsheetId: String, sheetTitle: String) {
        val rng = a1Range(sheetTitle, "A1:${LAST_COL}1")
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(rng)}?valueInputOption=RAW"
        val body = JSONObject().apply {
            put("range", rng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(listOf(Entry.SHEET_HEADERS)))
        }
        requestJson(accessToken, url, "PUT", body)
    }

    private fun applyIdeasStyling(accessToken: String, spreadsheetId: String, sheetId: Int?) {
        if (sheetId == null) return
        val requests = JSONArray()
        requests.put(
            JSONObject().put(
                "updateSheetProperties",
                JSONObject()
                    .put(
                        "properties",
                        JSONObject()
                            .put("sheetId", sheetId)
                            .put("gridProperties", JSONObject().put("frozenRowCount", 1))
                    )
                    .put("fields", "gridProperties.frozenRowCount")
            )
        )
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 0, 1, 0, 9))
                    .put(
                        "cell",
                        JSONObject().put(
                            "userEnteredFormat",
                            JSONObject()
                                .put("backgroundColor", JSONObject().put("red", 0.961).put("green", 0.945).put("blue", 0.984))
                                .put(
                                    "textFormat",
                                    JSONObject()
                                        .put("bold", true)
                                        .put("fontSize", 10)
                                        .put("foregroundColor", JSONObject().put("red", 0.11).put("green", 0.098).put("blue", 0.09))
                                )
                                .put("verticalAlignment", "MIDDLE")
                        )
                    )
                    .put("fields", "userEnteredFormat(backgroundColor,textFormat,verticalAlignment)")
            )
        )
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 0, 9))
                    .put("cell", JSONObject().put("userEnteredFormat", JSONObject().put("verticalAlignment", "TOP")))
                    .put("fields", "userEnteredFormat.verticalAlignment")
            )
        )
        for (col in listOf(0, 2)) {
            requests.put(
                JSONObject().put(
                    "repeatCell",
                    JSONObject()
                        .put("range", gridRange(sheetId, 1, null, col, col + 1))
                        .put("cell", JSONObject().put("userEnteredFormat", JSONObject().put("wrapStrategy", "WRAP")))
                        .put("fields", "userEnteredFormat.wrapStrategy")
                )
            )
        }
        val sizeVals = JSONArray().apply {
            listOf("small", "medium", "large", "XL").forEach { put(JSONObject().put("userEnteredValue", it)) }
        }
        requests.put(
            JSONObject().put(
                "setDataValidation",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 1, 2))
                    .put(
                        "rule",
                        JSONObject()
                            .put("condition", JSONObject().put("type", "ONE_OF_LIST").put("values", sizeVals))
                            .put("showCustomUi", true)
                            .put("strict", false)
                    )
            )
        )
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 3, 9))
                    .put(
                        "cell",
                        JSONObject().put(
                            "userEnteredFormat",
                            JSONObject().put(
                                "textFormat",
                                JSONObject()
                                    .put("fontSize", 9)
                                    .put("foregroundColor", JSONObject().put("red", 0.45).put("green", 0.43).put("blue", 0.41))
                            )
                        )
                    )
                    .put("fields", "userEnteredFormat.textFormat")
            )
        )
        val widths = listOf(420, 100, 180, 70, 180, 165, 165, 85, 85)
        widths.forEachIndexed { idx, px -> requests.put(colWidthReq(sheetId, idx, px)) }
        try {
            val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}:batchUpdate"
            requestJson(accessToken, url, "POST", JSONObject().put("requests", requests))
        } catch (_: Exception) {
            // Best-effort styling
        }
    }

    private fun writeIdeasHeaderRow(accessToken: String, spreadsheetId: String, sheetTitle: String) {
        val rng = a1Range(sheetTitle, "A1:${IDEAS_LAST_COL}1")
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(rng)}?valueInputOption=RAW"
        val body = JSONObject().apply {
            put("range", rng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(listOf(Idea.SHEET_HEADERS)))
        }
        requestJson(accessToken, url, "PUT", body)
    }

    private fun addIdeasSheet(accessToken: String, spreadsheetId: String): Triple<String, List<Idea>, Int> {
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}:batchUpdate"
        val req = JSONObject().put(
            "addSheet",
            JSONObject().put(
                "properties",
                JSONObject()
                    .put("title", DEFAULT_IDEAS_SHEET_TITLE)
                    .put("gridProperties", JSONObject().put("frozenRowCount", 1))
            )
        )
        val res = requestJson(accessToken, url, "POST", JSONObject().put("requests", JSONArray().put(req)))
        val props = res.optJSONArray("replies")?.optJSONObject(0)?.optJSONObject("addSheet")?.optJSONObject("properties")
        val title = props?.optString("title")?.takeIf { it.isNotBlank() } ?: DEFAULT_IDEAS_SHEET_TITLE
        val sheetId = if (props != null && props.has("sheetId")) props.optInt("sheetId") else null
        writeIdeasHeaderRow(accessToken, spreadsheetId, title)
        applyIdeasStyling(accessToken, spreadsheetId, sheetId)
        return Triple(title, emptyList(), 1)
    }

    private fun loadIdeasTab(
        accessToken: String,
        spreadsheetId: String,
        sheets: JSONArray?
    ): Triple<String, List<Idea>, Int> {
        var ideasProps: JSONObject? = null
        if (sheets != null) {
            for (i in 0 until sheets.length()) {
                val p = sheets.optJSONObject(i)?.optJSONObject("properties")
                if (p?.optString("title")?.equals(DEFAULT_IDEAS_SHEET_TITLE, ignoreCase = true) == true) {
                    ideasProps = p
                    break
                }
            }
        }
        if (ideasProps == null) {
            return addIdeasSheet(accessToken, spreadsheetId)
        }
        val title = ideasProps.optString("title").takeIf { it.isNotBlank() } ?: DEFAULT_IDEAS_SHEET_TITLE
        val sheetId = if (ideasProps.has("sheetId")) ideasProps.optInt("sheetId") else null
        val rng = a1Range(title, "A1:$IDEAS_LAST_COL")
        val valsUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}/values/${enc(rng)}"
        val valJson = requestJson(accessToken, valsUrl)
        val rows = jsonArrayToRows(valJson.optJSONArray("values"))
        if (rows.isEmpty()) {
            writeIdeasHeaderRow(accessToken, spreadsheetId, title)
            applyIdeasStyling(accessToken, spreadsheetId, sheetId)
            return Triple(title, emptyList(), 1)
        }
        return Triple(title, Idea.rowsToIdeas(rows), rows.size)
    }

    private fun applyHabitsStyling(accessToken: String, spreadsheetId: String, sheetId: Int?) {
        if (sheetId == null) return
        val requests = JSONArray()
        requests.put(
            JSONObject().put(
                "updateSheetProperties",
                JSONObject()
                    .put(
                        "properties",
                        JSONObject()
                            .put("sheetId", sheetId)
                            .put("gridProperties", JSONObject().put("frozenRowCount", 1))
                    )
                    .put("fields", "gridProperties.frozenRowCount")
            )
        )
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 0, 1, 0, 9))
                    .put(
                        "cell",
                        JSONObject().put(
                            "userEnteredFormat",
                            JSONObject()
                                .put("backgroundColor", JSONObject().put("red", 0.937).put("green", 0.976).put("blue", 0.969))
                                .put(
                                    "textFormat",
                                    JSONObject()
                                        .put("bold", true)
                                        .put("fontSize", 10)
                                        .put("foregroundColor", JSONObject().put("red", 0.11).put("green", 0.098).put("blue", 0.09))
                                )
                                .put("verticalAlignment", "MIDDLE")
                        )
                    )
                    .put("fields", "userEnteredFormat(backgroundColor,textFormat,verticalAlignment)")
            )
        )
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 1, null, 0, 2))
                    .put("cell", JSONObject().put("userEnteredFormat", JSONObject().put("wrapStrategy", "WRAP")))
                    .put("fields", "userEnteredFormat.wrapStrategy")
            )
        )
        listOf(260, 420, 70, 180, 165, 165, 85).forEachIndexed { idx, px -> requests.put(colWidthReq(sheetId, idx, px)) }
        try {
            val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}:batchUpdate"
            requestJson(accessToken, url, "POST", JSONObject().put("requests", requests))
        } catch (_: Exception) {
            // Best-effort styling
        }
    }

    private fun writeHabitsHeaderRow(accessToken: String, spreadsheetId: String, sheetTitle: String) {
        val rng = a1Range(sheetTitle, "A1:${HABITS_LAST_COL}1")
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(rng)}?valueInputOption=RAW"
        val body = JSONObject().apply {
            put("range", rng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(listOf(HabitStack.SHEET_HEADERS)))
        }
        requestJson(accessToken, url, "PUT", body)
    }

    private fun addHabitsSheet(accessToken: String, spreadsheetId: String): Triple<String, List<HabitStack>, Int> {
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}:batchUpdate"
        val req = JSONObject().put(
            "addSheet",
            JSONObject().put(
                "properties",
                JSONObject()
                    .put("title", DEFAULT_HABITS_SHEET_TITLE)
                    .put("gridProperties", JSONObject().put("frozenRowCount", 1))
            )
        )
        val res = requestJson(accessToken, url, "POST", JSONObject().put("requests", JSONArray().put(req)))
        val props = res.optJSONArray("replies")?.optJSONObject(0)?.optJSONObject("addSheet")?.optJSONObject("properties")
        val title = props?.optString("title")?.takeIf { it.isNotBlank() } ?: DEFAULT_HABITS_SHEET_TITLE
        val sheetId = if (props != null && props.has("sheetId")) props.optInt("sheetId") else null
        writeHabitsHeaderRow(accessToken, spreadsheetId, title)
        applyHabitsStyling(accessToken, spreadsheetId, sheetId)
        return Triple(title, emptyList(), 1)
    }

    private fun loadHabitsTab(
        accessToken: String,
        spreadsheetId: String,
        sheets: JSONArray?
    ): Triple<String, List<HabitStack>, Int> {
        var habitsProps: JSONObject? = null
        if (sheets != null) {
            for (i in 0 until sheets.length()) {
                val p = sheets.optJSONObject(i)?.optJSONObject("properties")
                if (p?.optString("title")?.equals(DEFAULT_HABITS_SHEET_TITLE, ignoreCase = true) == true) {
                    habitsProps = p
                    break
                }
            }
        }
        if (habitsProps == null) {
            return addHabitsSheet(accessToken, spreadsheetId)
        }
        val title = habitsProps.optString("title").takeIf { it.isNotBlank() } ?: DEFAULT_HABITS_SHEET_TITLE
        val sheetId = if (habitsProps.has("sheetId")) habitsProps.optInt("sheetId") else null
        val rng = a1Range(title, "A1:$HABITS_LAST_COL")
        val valsUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}/values/${enc(rng)}"
        val valJson = requestJson(accessToken, valsUrl)
        val rows = jsonArrayToRows(valJson.optJSONArray("values"))
        if (rows.isEmpty()) {
            writeHabitsHeaderRow(accessToken, spreadsheetId, title)
            applyHabitsStyling(accessToken, spreadsheetId, sheetId)
            return Triple(title, emptyList(), 1)
        }
        return Triple(title, HabitStack.rowsToHabits(rows), rows.size)
    }

    fun fetchHabits(
        accessToken: String,
        spreadsheetId: String,
        habitsSheetTitle: String
    ): Pair<List<HabitStack>, Int> {
        val title = habitsSheetTitle.ifBlank { DEFAULT_HABITS_SHEET_TITLE }
        val rng = a1Range(title, "A1:$HABITS_LAST_COL")
        val valsUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}/values/${enc(rng)}"
        val valJson = requestJson(accessToken, valsUrl)
        val rows = jsonArrayToRows(valJson.optJSONArray("values"))
        return HabitStack.rowsToHabits(rows) to maxOf(1, rows.size)
    }

    fun saveHabits(
        accessToken: String,
        spreadsheetId: String,
        habitsSheetTitle: String,
        habits: List<HabitStack>,
        prevRowCount: Int
    ): Int {
        val title = habitsSheetTitle.ifBlank { DEFAULT_HABITS_SHEET_TITLE }
        val rows = HabitStack.habitsToRows(habits)
        val newCount = rows.size
        val writeRng = a1Range(title, "A1:${HABITS_LAST_COL}$newCount")
        val writeUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(writeRng)}?valueInputOption=USER_ENTERED"
        val body = JSONObject().apply {
            put("range", writeRng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(rows, escapeUserEntered = true, escapeCols = setOf(0, 1)))
        }
        try {
            requestJson(accessToken, writeUrl, "PUT", body)
        } catch (e: GoogleApiException) {
            if (e.statusCode == 400) {
                addHabitsSheet(accessToken, spreadsheetId)
                requestJson(accessToken, writeUrl, "PUT", body)
            } else {
                throw e
            }
        }
        if (prevRowCount > newCount) {
            val clearRng = a1Range(title, "A${newCount + 1}:${HABITS_LAST_COL}$prevRowCount")
            val clearUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
                "/values/${enc(clearRng)}:clear"
            requestJson(accessToken, clearUrl, "POST", JSONObject())
        }
        return newCount
    }

    private fun parseSettingsRows(rows: List<List<String>>): Map<String, Pair<String, String>> {
        if (rows.isEmpty()) return emptyMap()
        val first = rows.first().map { it.trim().lowercase() }
        val hasHeader = "key" in first && "value" in first
        val kIdx = if (hasHeader) first.indexOf("key").coerceAtLeast(0) else 0
        val vIdx = if (hasHeader) first.indexOf("value").coerceAtLeast(1) else 1
        val uIdx = if (hasHeader) first.indexOf("updated_at").let { if (it >= 0) it else 2 } else 2
        val dataRows = if (hasHeader) rows.drop(1) else rows
        val out = LinkedHashMap<String, Pair<String, String>>()
        for (row in dataRows) {
            val k = row.getOrNull(kIdx)?.trim().orEmpty()
            if (k.isNotEmpty()) {
                val v = row.getOrNull(vIdx)?.trim().orEmpty()
                val u = row.getOrNull(uIdx)?.trim().orEmpty()
                out[k] = v to u
            }
        }
        return out
    }

    private fun writeSettingsHeaderRow(accessToken: String, spreadsheetId: String, sheetTitle: String) {
        val rng = a1Range(sheetTitle, "A1:${SETTINGS_LAST_COL}1")
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(rng)}?valueInputOption=RAW"
        val body = JSONObject().apply {
            put("range", rng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(listOf(SETTINGS_HEADERS)))
        }
        requestJson(accessToken, url, "PUT", body)
    }

    private fun applySettingsStyling(accessToken: String, spreadsheetId: String, sheetId: Int?) {
        if (sheetId == null) return
        val requests = JSONArray()
        requests.put(
            JSONObject().put(
                "updateSheetProperties",
                JSONObject()
                    .put(
                        "properties",
                        JSONObject()
                            .put("sheetId", sheetId)
                            .put("gridProperties", JSONObject().put("frozenRowCount", 1))
                    )
                    .put("fields", "gridProperties.frozenRowCount")
            )
        )
        requests.put(
            JSONObject().put(
                "repeatCell",
                JSONObject()
                    .put("range", gridRange(sheetId, 0, 1, 0, 3))
                    .put(
                        "cell",
                        JSONObject().put(
                            "userEnteredFormat",
                            JSONObject()
                                .put("backgroundColor", JSONObject().put("red", 0.945).put("green", 0.961).put("blue", 0.976))
                                .put(
                                    "textFormat",
                                    JSONObject()
                                        .put("bold", true)
                                        .put("fontSize", 10)
                                        .put("foregroundColor", JSONObject().put("red", 0.11).put("green", 0.098).put("blue", 0.09))
                                )
                                .put("verticalAlignment", "MIDDLE")
                        )
                    )
                    .put("fields", "userEnteredFormat(backgroundColor,textFormat,verticalAlignment)")
            )
        )
        listOf(220, 160, 180).forEachIndexed { idx, px -> requests.put(colWidthReq(sheetId, idx, px)) }
        try {
            val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}:batchUpdate"
            requestJson(accessToken, url, "POST", JSONObject().put("requests", requests))
        } catch (_: Exception) {
            // Best-effort styling
        }
    }

    private fun addSettingsSheet(accessToken: String, spreadsheetId: String): Triple<String, Map<String, Pair<String, String>>, Int> {
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}:batchUpdate"
        val req = JSONObject().put(
            "addSheet",
            JSONObject().put(
                "properties",
                JSONObject()
                    .put("title", DEFAULT_SETTINGS_SHEET_TITLE)
                    .put("gridProperties", JSONObject().put("frozenRowCount", 1))
            )
        )
        val res = requestJson(accessToken, url, "POST", JSONObject().put("requests", JSONArray().put(req)))
        val props = res.optJSONArray("replies")?.optJSONObject(0)?.optJSONObject("addSheet")?.optJSONObject("properties")
        val title = props?.optString("title")?.takeIf { it.isNotBlank() } ?: DEFAULT_SETTINGS_SHEET_TITLE
        val sheetId = if (props != null && props.has("sheetId")) props.optInt("sheetId") else null
        writeSettingsHeaderRow(accessToken, spreadsheetId, title)
        applySettingsStyling(accessToken, spreadsheetId, sheetId)
        return Triple(title, emptyMap(), 1)
    }

    private fun loadSettingsTab(
        accessToken: String,
        spreadsheetId: String,
        sheets: JSONArray?
    ): Triple<String, Map<String, Pair<String, String>>, Int> {
        var settingsProps: JSONObject? = null
        if (sheets != null) {
            for (i in 0 until sheets.length()) {
                val p = sheets.optJSONObject(i)?.optJSONObject("properties")
                if (p?.optString("title")?.equals(DEFAULT_SETTINGS_SHEET_TITLE, ignoreCase = true) == true) {
                    settingsProps = p
                    break
                }
            }
        }
        if (settingsProps == null) {
            return addSettingsSheet(accessToken, spreadsheetId)
        }
        val title = settingsProps.optString("title").takeIf { it.isNotBlank() } ?: DEFAULT_SETTINGS_SHEET_TITLE
        val sheetId = if (settingsProps.has("sheetId")) settingsProps.optInt("sheetId") else null
        val rng = a1Range(title, "A1:$SETTINGS_LAST_COL")
        val valsUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}/values/${enc(rng)}"
        val valJson = requestJson(accessToken, valsUrl)
        val rows = jsonArrayToRows(valJson.optJSONArray("values"))
        if (rows.isEmpty()) {
            writeSettingsHeaderRow(accessToken, spreadsheetId, title)
            applySettingsStyling(accessToken, spreadsheetId, sheetId)
            return Triple(title, emptyMap(), 1)
        }
        return Triple(title, parseSettingsRows(rows), rows.size)
    }

    fun fetchSettings(
        accessToken: String,
        spreadsheetId: String,
        settingsSheetTitle: String
    ): Pair<Map<String, Pair<String, String>>, Int> {
        val title = settingsSheetTitle.ifBlank { DEFAULT_SETTINGS_SHEET_TITLE }
        val rng = a1Range(title, "A1:$SETTINGS_LAST_COL")
        val valsUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}/values/${enc(rng)}"
        val valJson = requestJson(accessToken, valsUrl)
        val rows = jsonArrayToRows(valJson.optJSONArray("values"))
        return parseSettingsRows(rows) to maxOf(1, rows.size)
    }

    fun saveSettings(
        accessToken: String,
        spreadsheetId: String,
        settingsSheetTitle: String,
        settings: Map<String, Pair<String, String>>,
        prevRowCount: Int
    ): Int {
        val title = settingsSheetTitle.ifBlank { DEFAULT_SETTINGS_SHEET_TITLE }
        val rows = ArrayList<List<String>>(settings.size + 1).apply {
            add(SETTINGS_HEADERS)
            settings.keys.sorted().forEach { k ->
                val (v, u) = settings[k] ?: ("" to "")
                add(listOf(k, v, u))
            }
        }
        val newCount = rows.size
        val writeRng = a1Range(title, "A1:${SETTINGS_LAST_COL}$newCount")
        val writeUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(writeRng)}?valueInputOption=RAW"
        val body = JSONObject().apply {
            put("range", writeRng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(rows))
        }
        try {
            requestJson(accessToken, writeUrl, "PUT", body)
        } catch (e: GoogleApiException) {
            if (e.statusCode == 400) {
                addSettingsSheet(accessToken, spreadsheetId)
                requestJson(accessToken, writeUrl, "PUT", body)
            } else {
                throw e
            }
        }
        if (prevRowCount > newCount) {
            val clearRng = a1Range(title, "A${newCount + 1}:${SETTINGS_LAST_COL}$prevRowCount")
            val clearUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
                "/values/${enc(clearRng)}:clear"
            requestJson(accessToken, clearUrl, "POST", JSONObject())
        }
        return newCount
    }

    private fun findLifestreamSpreadsheetId(accessToken: String): String? {
        val q = "name = '$SPREADSHEET_NAME' and mimeType = 'application/vnd.google-apps.spreadsheet' and trashed = false"
        val url = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}" +
            "&fields=${enc("files(id,name,modifiedTime)")}" +
            "&orderBy=${enc("modifiedTime desc")}&pageSize=5"
        val json = requestJson(accessToken, url)
        val files = json.optJSONArray("files") ?: return null
        if (files.length() == 0) return null
        return files.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
    }

    private fun createLifestreamSpreadsheet(accessToken: String): LoadedSheet {
        val url = "https://sheets.googleapis.com/v4/spreadsheets"
        val body = JSONObject().apply {
            put("properties", JSONObject().put("title", SPREADSHEET_NAME))
            put(
                "sheets",
                JSONArray()
                    .put(
                        JSONObject().put(
                            "properties",
                            JSONObject()
                                .put("title", DEFAULT_SHEET_TITLE)
                                .put("gridProperties", JSONObject().put("frozenRowCount", 1))
                        )
                    )
                    .put(
                        JSONObject().put(
                            "properties",
                            JSONObject()
                                .put("title", DEFAULT_IDEAS_SHEET_TITLE)
                                .put("gridProperties", JSONObject().put("frozenRowCount", 1))
                        )
                    )
                    .put(
                        JSONObject().put(
                            "properties",
                            JSONObject()
                                .put("title", DEFAULT_HABITS_SHEET_TITLE)
                                .put("gridProperties", JSONObject().put("frozenRowCount", 1))
                        )
                    )
                    .put(
                        JSONObject().put(
                            "properties",
                            JSONObject()
                                .put("title", DEFAULT_SETTINGS_SHEET_TITLE)
                                .put("gridProperties", JSONObject().put("frozenRowCount", 1))
                        )
                    )
            )
        }
        val created = requestJson(accessToken, url, "POST", body)
        val sid = created.getString("spreadsheetId")
        val props = created.optJSONArray("sheets")?.optJSONObject(0)?.optJSONObject("properties")
        val title = props?.optString("title")?.takeIf { it.isNotBlank() } ?: DEFAULT_SHEET_TITLE
        val sheetId = if (props != null && props.has("sheetId")) props.optInt("sheetId") else null
        val ideasProps = created.optJSONArray("sheets")?.optJSONObject(1)?.optJSONObject("properties")
        val ideasTitle = ideasProps?.optString("title")?.takeIf { it.isNotBlank() } ?: DEFAULT_IDEAS_SHEET_TITLE
        val ideasSheetId = if (ideasProps != null && ideasProps.has("sheetId")) ideasProps.optInt("sheetId") else null
        val habitsProps = created.optJSONArray("sheets")?.optJSONObject(2)?.optJSONObject("properties")
        val habitsTitle = habitsProps?.optString("title")?.takeIf { it.isNotBlank() } ?: DEFAULT_HABITS_SHEET_TITLE
        val habitsSheetId = if (habitsProps != null && habitsProps.has("sheetId")) habitsProps.optInt("sheetId") else null
        val settingsProps = created.optJSONArray("sheets")?.optJSONObject(3)?.optJSONObject("properties")
        val settingsTitle = settingsProps?.optString("title")?.takeIf { it.isNotBlank() } ?: DEFAULT_SETTINGS_SHEET_TITLE
        val settingsSheetId = if (settingsProps != null && settingsProps.has("sheetId")) settingsProps.optInt("sheetId") else null
        writeHeaderRow(accessToken, sid, title)
        applySheetStyling(accessToken, sid, sheetId)
        writeIdeasHeaderRow(accessToken, sid, ideasTitle)
        applyIdeasStyling(accessToken, sid, ideasSheetId)
        writeHabitsHeaderRow(accessToken, sid, habitsTitle)
        applyHabitsStyling(accessToken, sid, habitsSheetId)
        writeSettingsHeaderRow(accessToken, sid, settingsTitle)
        applySettingsStyling(accessToken, sid, settingsSheetId)
        return LoadedSheet(
            spreadsheetId = sid,
            sheetTitle = title,
            entries = emptyList(),
            rowCount = 1,
            ideasSheetTitle = ideasTitle,
            ideas = emptyList(),
            ideasRowCount = 1,
            habitsSheetTitle = habitsTitle,
            habits = emptyList(),
            habitsRowCount = 1,
            settingsSheetTitle = settingsTitle,
            settings = emptyMap(),
            settingsRowCount = 1,
            created = true
        )
    }

    private fun loadExistingSpreadsheet(accessToken: String, spreadsheetId: String): LoadedSheet {
        val metaUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "?fields=${enc("properties.title,sheets.properties")}"
        val meta = requestJson(accessToken, metaUrl)
        val sheets = meta.optJSONArray("sheets")
        var chosenProps: JSONObject? = null
        if (sheets != null) {
            for (i in 0 until sheets.length()) {
                val p = sheets.optJSONObject(i)?.optJSONObject("properties")
                if (p?.optString("title") == DEFAULT_SHEET_TITLE) {
                    chosenProps = p
                    break
                }
            }
            if (chosenProps == null && sheets.length() > 0) {
                chosenProps = sheets.optJSONObject(0)?.optJSONObject("properties")
            }
        }
        val sheetTitle = chosenProps?.optString("title")?.takeIf { it.isNotBlank() } ?: DEFAULT_SHEET_TITLE
        val sheetId = if (chosenProps != null && chosenProps.has("sheetId")) chosenProps.optInt("sheetId") else null

        val (ideasTitle, ideasList, ideasRc) = try {
            loadIdeasTab(accessToken, spreadsheetId, sheets)
        } catch (_: Exception) {
            Triple(DEFAULT_IDEAS_SHEET_TITLE, emptyList(), 1)
        }

        val (habitsTitle, habitsList, habitsRc) = try {
            loadHabitsTab(accessToken, spreadsheetId, sheets)
        } catch (_: Exception) {
            Triple(DEFAULT_HABITS_SHEET_TITLE, emptyList(), 1)
        }

        val (settingsTitle, settingsMap, settingsRc) = try {
            loadSettingsTab(accessToken, spreadsheetId, sheets)
        } catch (_: Exception) {
            Triple(DEFAULT_SETTINGS_SHEET_TITLE, emptyMap(), 1)
        }

        val rng = a1Range(sheetTitle, "A1:$LAST_COL")
        val valsUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}/values/${enc(rng)}"
        val valJson = requestJson(accessToken, valsUrl)
        val rows = jsonArrayToRows(valJson.optJSONArray("values"))
        if (rows.isEmpty()) {
            writeHeaderRow(accessToken, spreadsheetId, sheetTitle)
            applySheetStyling(accessToken, spreadsheetId, sheetId)
            return LoadedSheet(
                spreadsheetId = spreadsheetId,
                sheetTitle = sheetTitle,
                entries = emptyList(),
                rowCount = 1,
                ideasSheetTitle = ideasTitle,
                ideas = ideasList,
                ideasRowCount = ideasRc,
                habitsSheetTitle = habitsTitle,
                habits = habitsList,
                habitsRowCount = habitsRc,
                settingsSheetTitle = settingsTitle,
                settings = settingsMap,
                settingsRowCount = settingsRc,
                created = false
            )
        }
        val entries = Entry.rowsToEntries(rows)
        val needsMigration = rows.first() != Entry.SHEET_HEADERS
        val finalRowCount = if (needsMigration) {
            val rc = saveEntries(accessToken, spreadsheetId, sheetTitle, entries, rows.size)
            applySheetStyling(accessToken, spreadsheetId, sheetId)
            rc
        } else {
            rows.size
        }
        return LoadedSheet(
            spreadsheetId = spreadsheetId,
            sheetTitle = sheetTitle,
            entries = entries,
            rowCount = finalRowCount,
            ideasSheetTitle = ideasTitle,
            ideas = ideasList,
            ideasRowCount = ideasRc,
            habitsSheetTitle = habitsTitle,
            habits = habitsList,
            habitsRowCount = habitsRc,
            settingsSheetTitle = settingsTitle,
            settings = settingsMap,
            settingsRowCount = settingsRc,
            created = false
        )
    }

    fun loadOrCreateLifestream(accessToken: String, existingSpreadsheetId: String? = null): LoadedSheet {
        if (!existingSpreadsheetId.isNullOrBlank()) {
            return loadExistingSpreadsheet(accessToken, existingSpreadsheetId)
        }
        val foundId = findLifestreamSpreadsheetId(accessToken)
        return if (foundId != null) {
            loadExistingSpreadsheet(accessToken, foundId)
        } else {
            createLifestreamSpreadsheet(accessToken)
        }
    }

    fun fetchEntries(
        accessToken: String,
        spreadsheetId: String,
        sheetTitle: String
    ): Pair<List<Entry>, Int> {
        val title = sheetTitle.ifBlank { DEFAULT_SHEET_TITLE }
        val rng = a1Range(title, "A1:$LAST_COL")
        val valsUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}/values/${enc(rng)}"
        val valJson = requestJson(accessToken, valsUrl)
        val rows = jsonArrayToRows(valJson.optJSONArray("values"))
        return Entry.rowsToEntries(rows) to maxOf(1, rows.size)
    }

    fun fetchIdeas(
        accessToken: String,
        spreadsheetId: String,
        ideasSheetTitle: String
    ): Pair<List<Idea>, Int> {
        val title = ideasSheetTitle.ifBlank { DEFAULT_IDEAS_SHEET_TITLE }
        val rng = a1Range(title, "A1:$IDEAS_LAST_COL")
        val valsUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}/values/${enc(rng)}"
        val valJson = requestJson(accessToken, valsUrl)
        val rows = jsonArrayToRows(valJson.optJSONArray("values"))
        return Idea.rowsToIdeas(rows) to maxOf(1, rows.size)
    }

    fun saveEntries(
        accessToken: String,
        spreadsheetId: String,
        sheetTitle: String,
        entries: List<Entry>,
        prevRowCount: Int
    ): Int {
        val rows = Entry.entriesToRows(entries)
        val newCount = rows.size
        val writeRng = a1Range(sheetTitle, "A1:${LAST_COL}$newCount")
        val writeUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(writeRng)}?valueInputOption=USER_ENTERED"
        val body = JSONObject().apply {
            put("range", writeRng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(rows, escapeUserEntered = true, plainTextCols = setOf(7)))
        }
        requestJson(accessToken, writeUrl, "PUT", body)

        if (prevRowCount > newCount) {
            val clearRng = a1Range(sheetTitle, "A${newCount + 1}:${LAST_COL}$prevRowCount")
            val clearUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
                "/values/${enc(clearRng)}:clear"
            requestJson(accessToken, clearUrl, "POST", JSONObject())
        }
        return newCount
    }

    fun saveIdeas(
        accessToken: String,
        spreadsheetId: String,
        ideasSheetTitle: String,
        ideas: List<Idea>,
        prevRowCount: Int
    ): Int {
        val title = ideasSheetTitle.ifBlank { DEFAULT_IDEAS_SHEET_TITLE }
        val rows = Idea.ideasToRows(ideas)
        val newCount = rows.size
        val writeRng = a1Range(title, "A1:${IDEAS_LAST_COL}$newCount")
        val writeUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(writeRng)}?valueInputOption=USER_ENTERED"
        val body = JSONObject().apply {
            put("range", writeRng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(rows, escapeUserEntered = true, escapeCols = setOf(0, 2)))
        }
        requestJson(accessToken, writeUrl, "PUT", body)

        if (prevRowCount > newCount) {
            val clearRng = a1Range(title, "A${newCount + 1}:${IDEAS_LAST_COL}$prevRowCount")
            val clearUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
                "/values/${enc(clearRng)}:clear"
            requestJson(accessToken, clearUrl, "POST", JSONObject())
        }
        return newCount
    }

    // --- Google Tasks API v1 (On-Demand Import) ---

    fun fetchTaskListsJson(tasksToken: String): String {
        val json = requestJson(tasksToken, "https://tasks.googleapis.com/tasks/v1/users/@me/lists?maxResults=100")
        val items = json.optJSONArray("items") ?: JSONArray()
        val out = JSONArray()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            out.put(
                JSONObject()
                    .put("id", item.optString("id", ""))
                    .put("title", item.optString("title", "Untitled list"))
            )
        }
        return out.toString()
    }

    private fun fetchTasksPages(
        tasksToken: String,
        listId: String,
        queryParams: String,
        maxPages: Int
    ): List<JSONObject> {
        val itemsOut = mutableListOf<JSONObject>()
        var pageToken: String? = null
        var pages = 0
        do {
            val base = "https://tasks.googleapis.com/tasks/v1/lists/${enc(listId)}/tasks" +
                "?maxResults=100&$queryParams"
            val url = if (pageToken.isNullOrBlank()) base else "$base&pageToken=${enc(pageToken)}"
            val json = requestJson(tasksToken, url)
            val items = json.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    if (item.optBoolean("deleted", false)) continue
                    itemsOut.add(item)
                }
            }
            pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
            pages++
        } while (pageToken != null && pages < maxPages)
        return itemsOut
    }

    fun fetchTasksInListJson(tasksToken: String, listId: String, includeCompleted: Boolean): String {
        if (listId == "__all__") {
            val listsArr = JSONArray(fetchTaskListsJson(tasksToken))
            val groups = JSONArray()
            for (i in 0 until listsArr.length()) {
                val lst = listsArr.optJSONObject(i) ?: continue
                val id = lst.optString("id", "")
                val title = lst.optString("title", "Tasks")
                if (id.isBlank()) continue
                val itemsArr = JSONArray(fetchTasksInListJson(tasksToken, id, includeCompleted))
                groups.put(
                    JSONObject()
                        .put("kind", "tasks#tasks")
                        .put("id", id)
                        .put("title", title)
                        .put("items", itemsArr)
                )
            }
            return JSONObject()
                .put("kind", "tasks#taskLists")
                .put("items", groups)
                .toString()
        }
        // Fetch active tasks separately + full completed/hidden/assigned history so active items are
        // never truncated by large historical lists while preserving recurrence history.
        val allHistory = fetchTasksPages(tasksToken, listId, "showCompleted=true&showHidden=true&showAssigned=true", 50)
        val activeOnly = fetchTasksPages(tasksToken, listId, "showCompleted=false&showHidden=false&showAssigned=true", 20)
        val byId = LinkedHashMap<String, JSONObject>()
        for (item in allHistory) {
            val id = item.optString("id", "")
            if (id.isNotBlank()) byId[id] = item
        }
        for (item in activeOnly) {
            val id = item.optString("id", "")
            if (id.isNotBlank()) byId[id] = item
        }
        val out = JSONArray()
        for (item in byId.values) {
            out.put(item)
        }
        return out.toString()
    }

    // --- Google Calendar API v3 (On-Demand Import) ---

    fun fetchCalendarListJson(calendarToken: String): String {
        val json = requestJson(
            calendarToken,
            "https://www.googleapis.com/calendar/v3/users/me/calendarList?maxResults=100"
        )
        val items = json.optJSONArray("items") ?: JSONArray()
        val out = JSONArray()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = item.optString("id", "")
            val summary = item.optString("summaryOverride", "").ifBlank {
                item.optString("summary", "").ifBlank { id.ifBlank { "Calendar" } }
            }
            out.put(
                JSONObject()
                    .put("id", id)
                    .put("summary", summary)
                    .put("primary?", item.optBoolean("primary", false))
            )
        }
        return out.toString()
    }

    fun fetchCalendarEventsJson(calendarToken: String, calendarId: String, timeMinIso: String?): String {
        val out = JSONArray()
        var pageToken: String? = null
        var pages = 0
        val minParam = if (!timeMinIso.isNullOrBlank()) {
            "&timeMin=${enc("${timeMinIso}T00:00:00Z")}"
        } else {
            ""
        }
        do {
            val base = "https://www.googleapis.com/calendar/v3/calendars/${enc(calendarId)}/events" +
                "?maxResults=250&showDeleted=false$minParam"
            val url = if (pageToken.isNullOrBlank()) base else "$base&pageToken=${enc(pageToken)}"
            val json = requestJson(calendarToken, url)
            val items = json.optJSONArray("items")
            if (items != null) {
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    if (item.optString("status", "") == "cancelled") continue
                    out.put(item)
                }
            }
            pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
            pages++
        } while (pageToken != null && pages < 10)
        return out.toString()
    }
}
