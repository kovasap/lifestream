package com.lifestream.app.data

import android.content.Context
import android.content.Intent
import com.lifestream.app.notifications.NotificationScheduler
import com.lifestream.app.notifications.SyncWorker
import com.lifestream.app.widget.LifestreamWidgetProvider
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

data class AppSettings(
    val eventLeadMinutes: Int = 15,
    val taskNotifyHour: Int = 9,
    val taskNotifyMinute: Int = 0,
    val widgetPastObsCount: Int = 4
)

/**
 * Single source of truth for Lifestream on Android.
 * Coordinates local persistence, Google Sheets sync, the home screen schedule widget,
 * upcoming event/task notifications, and live updates to the WebView UI.
 */
class LifestreamRepository(private val appContext: Context) {

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var storageMode: String?
        get() = prefs.getString(KEY_STORAGE_MODE, null)
        set(value) = prefs.edit().putString(KEY_STORAGE_MODE, value).apply()

    var spreadsheetId: String?
        get() = prefs.getString(KEY_SPREADSHEET_ID, null)
        set(value) = prefs.edit().putString(KEY_SPREADSHEET_ID, value).apply()

    var sheetTitle: String
        get() = prefs.getString(KEY_SHEET_TITLE, "Entries") ?: "Entries"
        set(value) = prefs.edit().putString(KEY_SHEET_TITLE, value).apply()

    var sheetRowCount: Int
        get() = prefs.getInt(KEY_SHEET_ROW_COUNT, 1)
        set(value) = prefs.edit().putInt(KEY_SHEET_ROW_COUNT, value).apply()

    var lastSyncMillis: Long
        get() = prefs.getLong(KEY_LAST_SYNC_MILLIS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNC_MILLIS, value).apply()

    var hideCompleted: Boolean
        get() = prefs.getBoolean(KEY_HIDE_COMPLETED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HIDE_COMPLETED, value).apply()
            LifestreamWidgetProvider.notifyDataChanged(appContext)
        }

    var widgetShowPastObservations: Boolean
        get() = prefs.getBoolean(KEY_WIDGET_SHOW_PAST_OBS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_WIDGET_SHOW_PAST_OBS, value).apply()
            LifestreamWidgetProvider.notifyDataChanged(appContext)
        }

    fun getSettings(): AppSettings {
        return AppSettings(
            eventLeadMinutes = prefs.getInt(KEY_EVENT_LEAD_MINUTES, 15),
            taskNotifyHour = prefs.getInt(KEY_TASK_NOTIFY_HOUR, 9),
            taskNotifyMinute = prefs.getInt(KEY_TASK_NOTIFY_MINUTE, 0),
            widgetPastObsCount = prefs.getInt(KEY_WIDGET_PAST_OBS_COUNT, 4).coerceIn(1, 50)
        )
    }

    fun saveSettings(settings: AppSettings) {
        prefs.edit()
            .putInt(KEY_EVENT_LEAD_MINUTES, settings.eventLeadMinutes.coerceIn(0, 240))
            .putInt(KEY_TASK_NOTIFY_HOUR, settings.taskNotifyHour.coerceIn(0, 23))
            .putInt(KEY_TASK_NOTIFY_MINUTE, settings.taskNotifyMinute.coerceIn(0, 59))
            .putInt(KEY_WIDGET_PAST_OBS_COUNT, settings.widgetPastObsCount.coerceIn(1, 50))
            .apply()
        NotificationScheduler.rescheduleAll(appContext, loadCachedEntries(), getSettings())
        LifestreamWidgetProvider.notifyDataChanged(appContext)
    }

    fun loadCachedEntries(): List<Entry> {
        return try {
            Entry.listFromJson(prefs.getString(KEY_ENTRIES_JSON, null))
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCachedEntries(entries: List<Entry>) {
        val sorted = Entry.sortEntries(entries)
        prefs.edit().putString(KEY_ENTRIES_JSON, Entry.listToJson(sorted)).apply()
        LifestreamWidgetProvider.notifyDataChanged(appContext)
        NotificationScheduler.rescheduleAll(appContext, sorted, getSettings())
        broadcastEntriesUpdated()
    }

    fun enterDemoMode(): List<Entry> {
        storageMode = "demo"
        val existing = loadCachedEntries()
        val entries = if (existing.isEmpty()) Entry.sampleDemoEntries() else existing
        saveCachedEntries(entries)
        return entries
    }

    fun signOut() {
        prefs.edit()
            .remove(KEY_STORAGE_MODE)
            .remove(KEY_SPREADSHEET_ID)
            .remove(KEY_SHEET_TITLE)
            .remove(KEY_SHEET_ROW_COUNT)
            .remove(KEY_ENTRIES_JSON)
            .apply()
        LifestreamWidgetProvider.notifyDataChanged(appContext)
        NotificationScheduler.cancelAll(appContext)
        broadcastEntriesUpdated()
    }

    fun toggleTaskCompleted(
        entryId: String,
        forceCompleted: Boolean? = null,
        occurrenceDate: String? = null
    ): Entry? {
        val now = Instant.now().toString()
        var updatedEntry: Entry? = null
        val updatedList = loadCachedEntries().map { e ->
            if (e.id == entryId && e.type == EntryType.TASK) {
                if (e.isRecurringTask()) {
                    val d = Entry.normalizeDate(occurrenceDate) ?: java.time.LocalDate.now().toString()
                    val wasDone = e.completedDates.contains(d)
                    val nextDone = forceCompleted ?: !wasDone
                    val nextDates = if (nextDone) e.completedDates + d else e.completedDates - d
                    e.copy(completedDates = nextDates, updatedAt = now).also { updatedEntry = it }
                } else {
                    val nextDone = forceCompleted ?: !e.completed
                    e.copy(completed = nextDone, updatedAt = now).also { updatedEntry = it }
                }
            } else {
                e
            }
        }
        if (updatedEntry != null) {
            saveCachedEntries(updatedList)
            if (storageMode == "google") {
                SyncWorker.enqueueImmediateUpload(appContext)
            }
        }
        return updatedEntry
    }

    fun rescheduleEntry(entryId: String, targetDateIso: String): Entry? {
        val current = loadCachedEntries()
        val updated = Entry.moveEntryToDate(current, entryId, targetDateIso)
        if (updated == current) return null
        saveCachedEntries(updated)
        if (storageMode == "google") {
            SyncWorker.enqueueImmediateUpload(appContext)
        }
        return updated.firstOrNull { it.id == entryId }
    }

    fun loadFromGoogle(accessToken: String): LoadedSheet {
        val loaded = GoogleSheetsClient.loadOrCreateLifestream(accessToken, spreadsheetId)
        storageMode = "google"
        spreadsheetId = loaded.spreadsheetId
        sheetTitle = loaded.sheetTitle
        sheetRowCount = loaded.rowCount
        lastSyncMillis = System.currentTimeMillis()
        saveCachedEntries(loaded.entries)
        return loaded
    }

    fun pushToGoogle(accessToken: String, entries: List<Entry>): Int {
        val sid = spreadsheetId
            ?: GoogleSheetsClient.loadOrCreateLifestream(accessToken, null).also {
                spreadsheetId = it.spreadsheetId
                sheetTitle = it.sheetTitle
                sheetRowCount = it.rowCount
            }.spreadsheetId
        val newRowCount = GoogleSheetsClient.saveEntries(
            accessToken = accessToken,
            spreadsheetId = sid,
            sheetTitle = sheetTitle,
            entries = entries,
            prevRowCount = sheetRowCount
        )
        sheetRowCount = newRowCount
        lastSyncMillis = System.currentTimeMillis()
        return newRowCount
    }

    fun buildBridgeStateJson(
        authStatusOverride: String? = null,
        syncStatus: String = "synced",
        syncError: String? = null,
        authError: String? = null,
        scrollToToday: Boolean = false
    ): String {
        val mode = storageMode
        val authStatus = authStatusOverride ?: if (mode != null) "ready" else "signed-out"
        val entries = loadCachedEntries()
        return JSONObject().apply {
            if (mode != null) put("storageMode", mode)
            put("authStatus", authStatus)
            put("entries", JSONArray(Entry.listToJson(entries)))
            if (spreadsheetId != null) put("spreadsheetId", spreadsheetId)
            put("sheetTitle", sheetTitle)
            put("syncStatus", syncStatus)
            put("syncError", syncError ?: JSONObject.NULL)
            put("authError", authError ?: JSONObject.NULL)
            if (scrollToToday) put("scrollToToday", true)
        }.toString()
    }

    private fun broadcastEntriesUpdated() {
        val intent = Intent(ACTION_DATA_UPDATED).setPackage(appContext.packageName)
        appContext.sendBroadcast(intent)
    }

    companion object {
        private const val PREFS_NAME = "lifestream_store"
        private const val KEY_STORAGE_MODE = "storage_mode"
        private const val KEY_SPREADSHEET_ID = "spreadsheet_id"
        private const val KEY_SHEET_TITLE = "sheet_title"
        private const val KEY_SHEET_ROW_COUNT = "sheet_row_count"
        private const val KEY_LAST_SYNC_MILLIS = "last_sync_millis"
        private const val KEY_ENTRIES_JSON = "entries_json"
        private const val KEY_HIDE_COMPLETED = "hide_completed"
        private const val KEY_EVENT_LEAD_MINUTES = "event_lead_minutes"
        private const val KEY_TASK_NOTIFY_HOUR = "task_notify_hour"
        private const val KEY_TASK_NOTIFY_MINUTE = "task_notify_minute"
        private const val KEY_WIDGET_SHOW_PAST_OBS = "widget_show_past_obs"
        private const val KEY_WIDGET_PAST_OBS_COUNT = "widget_past_obs_count"

        const val ACTION_DATA_UPDATED = "com.lifestream.app.ACTION_DATA_UPDATED"
    }
}
