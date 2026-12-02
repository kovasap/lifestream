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
    val created: Boolean
)

/**
 * Direct REST client for Google Drive API v3 and Google Sheets API v4 using the
 * minimal per-file `https://www.googleapis.com/auth/drive.file` scope.
 * Uses the exact same "Lifestream" sheet schema as the ClojureScript web app.
 */
object GoogleSheetsClient {
    private const val SPREADSHEET_NAME = "Lifestream"
    private const val DEFAULT_SHEET_TITLE = "Entries"

    private fun enc(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun a1Range(sheetTitle: String, rangeSpec: String): String {
        val escaped = sheetTitle.replace("'", "''")
        return "'$escaped'!$rangeSpec"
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

    private fun rowsToJsonArray(rows: List<List<String>>): JSONArray {
        val outer = JSONArray()
        for (row in rows) {
            val inner = JSONArray()
            for (cell in row) inner.put(cell)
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

    private fun writeHeaderRow(accessToken: String, spreadsheetId: String, sheetTitle: String) {
        val rng = a1Range(sheetTitle, "A1:I1")
        val url = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(rng)}?valueInputOption=RAW"
        val body = JSONObject().apply {
            put("range", rng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(listOf(Entry.SHEET_HEADERS)))
        }
        requestJson(accessToken, url, "PUT", body)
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
                JSONArray().put(
                    JSONObject().put(
                        "properties",
                        JSONObject()
                            .put("title", DEFAULT_SHEET_TITLE)
                            .put("gridProperties", JSONObject().put("frozenRowCount", 1))
                    )
                )
            )
        }
        val created = requestJson(accessToken, url, "POST", body)
        val sid = created.getString("spreadsheetId")
        val title = created.optJSONArray("sheets")
            ?.optJSONObject(0)
            ?.optJSONObject("properties")
            ?.optString("title")
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_SHEET_TITLE
        writeHeaderRow(accessToken, sid, title)
        return LoadedSheet(sid, title, emptyList(), 1, created = true)
    }

    private fun loadExistingSpreadsheet(accessToken: String, spreadsheetId: String): LoadedSheet {
        val metaUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "?fields=${enc("properties.title,sheets.properties")}"
        val meta = requestJson(accessToken, metaUrl)
        val sheets = meta.optJSONArray("sheets")
        var chosenTitle: String? = null
        if (sheets != null) {
            for (i in 0 until sheets.length()) {
                val t = sheets.optJSONObject(i)?.optJSONObject("properties")?.optString("title")
                if (t == DEFAULT_SHEET_TITLE) {
                    chosenTitle = t
                    break
                }
            }
            if (chosenTitle == null && sheets.length() > 0) {
                chosenTitle = sheets.optJSONObject(0)?.optJSONObject("properties")?.optString("title")
            }
        }
        val sheetTitle = chosenTitle?.takeIf { it.isNotBlank() } ?: DEFAULT_SHEET_TITLE

        val rng = a1Range(sheetTitle, "A1:I")
        val valsUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}/values/${enc(rng)}"
        val valJson = requestJson(accessToken, valsUrl)
        val rows = jsonArrayToRows(valJson.optJSONArray("values"))
        if (rows.isEmpty()) {
            writeHeaderRow(accessToken, spreadsheetId, sheetTitle)
            return LoadedSheet(spreadsheetId, sheetTitle, emptyList(), 1, created = false)
        }
        return LoadedSheet(
            spreadsheetId = spreadsheetId,
            sheetTitle = sheetTitle,
            entries = Entry.rowsToEntries(rows),
            rowCount = rows.size,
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

    fun saveEntries(
        accessToken: String,
        spreadsheetId: String,
        sheetTitle: String,
        entries: List<Entry>,
        prevRowCount: Int
    ): Int {
        val rows = Entry.entriesToRows(entries)
        val newCount = rows.size
        val writeRng = a1Range(sheetTitle, "A1:I$newCount")
        val writeUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
            "/values/${enc(writeRng)}?valueInputOption=RAW"
        val body = JSONObject().apply {
            put("range", writeRng)
            put("majorDimension", "ROWS")
            put("values", rowsToJsonArray(rows))
        }
        requestJson(accessToken, writeUrl, "PUT", body)

        if (prevRowCount > newCount) {
            val clearRng = a1Range(sheetTitle, "A${newCount + 1}:I$prevRowCount")
            val clearUrl = "https://sheets.googleapis.com/v4/spreadsheets/${enc(spreadsheetId)}" +
                "/values/${enc(clearRng)}:clear"
            requestJson(accessToken, clearUrl, "POST", JSONObject())
        }
        return newCount
    }
}
