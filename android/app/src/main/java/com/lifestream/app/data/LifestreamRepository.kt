package com.lifestream.app.data

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.lifestream.app.notifications.NotificationReceiver
import com.lifestream.app.notifications.NotificationScheduler
import com.lifestream.app.notifications.SyncWorker
import com.lifestream.app.widget.AspirationalWidgetProvider
import com.lifestream.app.widget.LifestreamWidgetProvider
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    var ideasSheetTitle: String
        get() = prefs.getString(KEY_IDEAS_SHEET_TITLE, "Aspirational") ?: "Aspirational"
        set(value) = prefs.edit().putString(KEY_IDEAS_SHEET_TITLE, value).apply()

    var ideasRowCount: Int
        get() = prefs.getInt(KEY_IDEAS_ROW_COUNT, 1)
        set(value) = prefs.edit().putInt(KEY_IDEAS_ROW_COUNT, value).apply()

    var habitsSheetTitle: String
        get() = prefs.getString(KEY_HABITS_SHEET_TITLE, "Habit Stacks") ?: "Habit Stacks"
        set(value) = prefs.edit().putString(KEY_HABITS_SHEET_TITLE, value).apply()

    var habitsRowCount: Int
        get() = prefs.getInt(KEY_HABITS_ROW_COUNT, 1)
        set(value) = prefs.edit().putInt(KEY_HABITS_ROW_COUNT, value).apply()

    var settingsSheetTitle: String
        get() = prefs.getString(KEY_SETTINGS_SHEET_TITLE, "Settings") ?: "Settings"
        set(value) = prefs.edit().putString(KEY_SETTINGS_SHEET_TITLE, value).apply()

    var settingsRowCount: Int
        get() = prefs.getInt(KEY_SETTINGS_ROW_COUNT, 1)
        set(value) = prefs.edit().putInt(KEY_SETTINGS_ROW_COUNT, value).apply()

    var ideasPanelPosition: String
        get() = if (prefs.getString(KEY_IDEAS_PANEL_POSITION, "right") == "left") "left" else "right"
        set(value) = prefs.edit().putString(KEY_IDEAS_PANEL_POSITION, if (value == "left") "left" else "right").apply()

    var ideasPanelCollapsed: Boolean
        get() = prefs.getBoolean(KEY_IDEAS_PANEL_COLLAPSED, false)
        set(value) = prefs.edit().putBoolean(KEY_IDEAS_PANEL_COLLAPSED, value).apply()

    var habitsPanelCollapsed: Boolean
        get() = prefs.getBoolean(KEY_HABITS_PANEL_COLLAPSED, true)
        set(value) = prefs.edit().putBoolean(KEY_HABITS_PANEL_COLLAPSED, value).apply()

    var theme: String
        get() = normalizeTheme(prefs.getString(KEY_THEME, "air"))
        set(value) = prefs.edit().putString(KEY_THEME, normalizeTheme(value)).apply()

    var lastSyncMillis: Long
        get() = prefs.getLong(KEY_LAST_SYNC_MILLIS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNC_MILLIS, value).apply()

    var entriesDirty: Boolean
        get() = prefs.getBoolean(KEY_ENTRIES_DIRTY, false)
        set(value) = prefs.edit().putBoolean(KEY_ENTRIES_DIRTY, value).apply()

    var ideasDirty: Boolean
        get() = prefs.getBoolean(KEY_IDEAS_DIRTY, false)
        set(value) = prefs.edit().putBoolean(KEY_IDEAS_DIRTY, value).apply()

    var habitsDirty: Boolean
        get() = prefs.getBoolean(KEY_HABITS_DIRTY, false)
        set(value) = prefs.edit().putBoolean(KEY_HABITS_DIRTY, value).apply()

    var settingsDirty: Boolean
        get() = prefs.getBoolean(KEY_SETTINGS_DIRTY, false)
        set(value) = prefs.edit().putBoolean(KEY_SETTINGS_DIRTY, value).apply()

    fun hasPendingLocalChanges(): Boolean =
        entriesDirty || ideasDirty || habitsDirty || settingsDirty

    fun isNetworkAvailable(): Boolean {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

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

    fun loadSyncedEntries(): List<Entry>? {
        val raw = prefs.getString(KEY_SYNCED_ENTRIES_JSON, null) ?: return null
        return try {
            Entry.listFromJson(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun saveSyncedEntries(entries: List<Entry>) {
        val sorted = Entry.sortEntries(entries)
        prefs.edit().putString(KEY_SYNCED_ENTRIES_JSON, Entry.listToJson(sorted)).apply()
    }

    fun saveCachedEntries(
        entries: List<Entry>,
        markDirty: Boolean = false,
        broadcast: Boolean = true
    ) {
        val sorted = Entry.sortEntries(entries)
        prefs.edit().apply {
            putString(KEY_ENTRIES_JSON, Entry.listToJson(sorted))
            if (markDirty) putBoolean(KEY_ENTRIES_DIRTY, true)
        }.apply()
        LifestreamWidgetProvider.notifyDataChanged(appContext)
        NotificationScheduler.rescheduleAll(appContext, sorted, getSettings())
        NotificationReceiver.purgeCompletedTaskNotifications(appContext, sorted)
        if (broadcast) {
            broadcastEntriesUpdated()
        }
    }

    fun loadCachedIdeas(): List<Idea> {
        return try {
            Idea.listFromJson(prefs.getString(KEY_IDEAS_JSON, null))
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun loadSyncedIdeas(): List<Idea>? {
        val raw = prefs.getString(KEY_SYNCED_IDEAS_JSON, null) ?: return null
        return try {
            Idea.listFromJson(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun saveSyncedIdeas(ideas: List<Idea>) {
        val sorted = Idea.sortIdeas(ideas)
        prefs.edit().putString(KEY_SYNCED_IDEAS_JSON, Idea.listToJson(sorted)).apply()
    }

    fun saveCachedIdeas(
        ideas: List<Idea>,
        markDirty: Boolean = false,
        broadcast: Boolean = true
    ) {
        val sorted = Idea.sortIdeas(ideas)
        prefs.edit().apply {
            putString(KEY_IDEAS_JSON, Idea.listToJson(sorted))
            if (markDirty) putBoolean(KEY_IDEAS_DIRTY, true)
        }.apply()
        AspirationalWidgetProvider.notifyDataChanged(appContext)
        if (broadcast) {
            broadcastEntriesUpdated()
        }
    }

    fun loadCachedHabits(): List<HabitStack> {
        return try {
            HabitStack.listFromJson(prefs.getString(KEY_HABITS_JSON, null))
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun loadSyncedHabits(): List<HabitStack>? {
        val raw = prefs.getString(KEY_SYNCED_HABITS_JSON, null) ?: return null
        return try {
            HabitStack.listFromJson(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun saveSyncedHabits(habits: List<HabitStack>) {
        val sorted = HabitStack.sortHabits(habits)
        prefs.edit().putString(KEY_SYNCED_HABITS_JSON, HabitStack.listToJson(sorted)).apply()
    }

    fun saveCachedHabits(
        habits: List<HabitStack>,
        markDirty: Boolean = false,
        broadcast: Boolean = true
    ) {
        val sorted = HabitStack.sortHabits(habits)
        prefs.edit().apply {
            putString(KEY_HABITS_JSON, HabitStack.listToJson(sorted))
            if (markDirty) putBoolean(KEY_HABITS_DIRTY, true)
        }.apply()
        if (broadcast) {
            broadcastEntriesUpdated()
        }
    }

    fun enterDemoMode(): List<Entry> {
        storageMode = "demo"
        val existing = loadCachedEntries()
        val entries = if (existing.isEmpty()) Entry.sampleDemoEntries() else existing
        val existingIdeas = loadCachedIdeas()
        val ideas = if (existingIdeas.isEmpty()) Idea.sampleDemoIdeas() else existingIdeas
        val existingHabits = loadCachedHabits()
        val habits = if (existingHabits.isEmpty()) HabitStack.sampleDemoHabits() else existingHabits
        prefs.edit()
            .putString(KEY_IDEAS_JSON, Idea.listToJson(Idea.sortIdeas(ideas)))
            .putString(KEY_HABITS_JSON, HabitStack.listToJson(HabitStack.sortHabits(habits)))
            .apply()
        AspirationalWidgetProvider.notifyDataChanged(appContext)
        saveCachedEntries(entries)
        return entries
    }

    fun signOut() {
        prefs.edit()
            .remove(KEY_STORAGE_MODE)
            .remove(KEY_SPREADSHEET_ID)
            .remove(KEY_SHEET_TITLE)
            .remove(KEY_SHEET_ROW_COUNT)
            .remove(KEY_IDEAS_SHEET_TITLE)
            .remove(KEY_IDEAS_ROW_COUNT)
            .remove(KEY_HABITS_SHEET_TITLE)
            .remove(KEY_HABITS_ROW_COUNT)
            .remove(KEY_ENTRIES_JSON)
            .remove(KEY_SYNCED_ENTRIES_JSON)
            .remove(KEY_IDEAS_JSON)
            .remove(KEY_SYNCED_IDEAS_JSON)
            .remove(KEY_HABITS_JSON)
            .remove(KEY_SYNCED_HABITS_JSON)
            .remove(KEY_ENTRIES_DIRTY)
            .remove(KEY_IDEAS_DIRTY)
            .remove(KEY_HABITS_DIRTY)
            .remove(KEY_SETTINGS_DIRTY)
            .apply()
        LifestreamWidgetProvider.notifyDataChanged(appContext)
        AspirationalWidgetProvider.notifyDataChanged(appContext)
        NotificationScheduler.cancelAll(appContext)
        NotificationReceiver.cancelAllActiveNotifications(appContext)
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
            saveCachedEntries(updatedList, markDirty = storageMode == "google", broadcast = true)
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
        saveCachedEntries(updated, markDirty = storageMode == "google", broadcast = true)
        if (storageMode == "google") {
            SyncWorker.enqueueImmediateUpload(appContext)
        }
        return updated.firstOrNull { it.id == entryId }
    }

    private fun ensureSpreadsheetMetadata(accessToken: String): String {
        val existing = spreadsheetId
        if (!existing.isNullOrBlank()) return existing
        val loaded = GoogleSheetsClient.loadOrCreateLifestream(accessToken, null)
        storageMode = "google"
        spreadsheetId = loaded.spreadsheetId
        sheetTitle = loaded.sheetTitle
        sheetRowCount = loaded.rowCount
        ideasSheetTitle = loaded.ideasSheetTitle
        ideasRowCount = loaded.ideasRowCount
        return loaded.spreadsheetId
    }

    private fun loadFromGoogleLocked(accessToken: String, broadcast: Boolean): LoadedSheet {
        val entriesBefore = loadCachedEntries()
        val ideasBefore = loadCachedIdeas()
        val habitsBefore = loadCachedHabits()
        val loaded = GoogleSheetsClient.loadOrCreateLifestream(accessToken, spreadsheetId)
        storageMode = "google"
        spreadsheetId = loaded.spreadsheetId
        sheetTitle = loaded.sheetTitle
        sheetRowCount = loaded.rowCount
        ideasSheetTitle = loaded.ideasSheetTitle
        ideasRowCount = loaded.ideasRowCount
        habitsSheetTitle = loaded.habitsSheetTitle
        habitsRowCount = loaded.habitsRowCount
        settingsSheetTitle = loaded.settingsSheetTitle
        settingsRowCount = loaded.settingsRowCount
        loaded.settings["ideas_panel_position"]?.first?.let {
            if (!settingsDirty) ideasPanelPosition = it
        }
        loaded.settings["ideas_panel_collapsed"]?.first?.let {
            if (!settingsDirty) ideasPanelCollapsed = it.lowercase() in setOf("true", "1", "yes")
        }
        loaded.settings["habits_panel_collapsed"]?.first?.let {
            if (!settingsDirty) habitsPanelCollapsed = it.lowercase() in setOf("true", "1", "yes")
        }
        loaded.settings["theme"]?.first?.let {
            if (!settingsDirty) theme = normalizeTheme(it)
        }
        lastSyncMillis = System.currentTimeMillis()
        saveSyncedEntries(loaded.entries)
        saveSyncedIdeas(loaded.ideas)
        saveSyncedHabits(loaded.habits)

        // If the user made a local edit while this network pull was in flight, merge instead of clobbering
        val finalIdeas = if (ideasDirty) {
            SyncMerger.mergeIdeas(ideasBefore, loadCachedIdeas(), loaded.ideas)
        } else {
            ideasDirty = false
            loaded.ideas
        }
        val finalHabits = if (habitsDirty) {
            SyncMerger.mergeHabits(habitsBefore, loadCachedHabits(), loaded.habits)
        } else {
            habitsDirty = false
            loaded.habits
        }
        prefs.edit()
            .putString(KEY_IDEAS_JSON, Idea.listToJson(Idea.sortIdeas(finalIdeas)))
            .putString(KEY_HABITS_JSON, HabitStack.listToJson(HabitStack.sortHabits(finalHabits)))
            .apply()
        AspirationalWidgetProvider.notifyDataChanged(appContext)

        val finalEntries = if (entriesDirty) {
            SyncMerger.mergeEntries(entriesBefore, loadCachedEntries(), loaded.entries)
        } else {
            entriesDirty = false
            loaded.entries
        }
        saveCachedEntries(finalEntries, markDirty = entriesDirty, broadcast = broadcast)
        return loaded.copy(entries = finalEntries, ideas = finalIdeas, habits = finalHabits)
    }

    /**
     * 3-way merges local entries with the latest Google Sheet rows, writes back if needed,
     * and reconciles any edits made while the network request was in flight.
     * Returns true if the local cached entries changed (e.g. remote edits were merged in).
     */
    private fun syncEntriesLocked(accessToken: String, broadcastIfChanged: Boolean): Boolean {
        val sid = ensureSpreadsheetMetadata(accessToken)
        val localAtStart = loadCachedEntries()
        val base = loadSyncedEntries()
        val wasDirty = entriesDirty

        val (remoteEntries, remoteRowCount) = GoogleSheetsClient.fetchEntries(
            accessToken = accessToken,
            spreadsheetId = sid,
            sheetTitle = sheetTitle
        )
        val merged = SyncMerger.mergeEntries(base, localAtStart, remoteEntries)
        val needsWrite = wasDirty || !SyncMerger.sameEntryListContent(merged, remoteEntries)
        val finalRowCount = if (needsWrite) {
            GoogleSheetsClient.saveEntries(
                accessToken = accessToken,
                spreadsheetId = sid,
                sheetTitle = sheetTitle,
                entries = merged,
                prevRowCount = maxOf(sheetRowCount, remoteRowCount)
            )
        } else {
            remoteRowCount
        }
        sheetRowCount = finalRowCount
        saveSyncedEntries(merged)
        lastSyncMillis = System.currentTimeMillis()

        val current = loadCachedEntries()
        return if (SyncMerger.sameEntryListContent(current, localAtStart)) {
            entriesDirty = false
            val changed = !SyncMerger.sameEntryListContent(merged, localAtStart)
            if (changed) {
                saveCachedEntries(merged, markDirty = false, broadcast = broadcastIfChanged)
            } else {
                NotificationReceiver.purgeCompletedTaskNotifications(appContext, merged)
            }
            changed
        } else {
            val reconciled = SyncMerger.mergeEntries(localAtStart, current, merged)
            saveCachedEntries(reconciled, markDirty = true, broadcast = broadcastIfChanged)
            true
        }
    }

    /**
     * 3-way merges local Aspirational ideas with the latest Google Sheet rows.
     * Returns true if the local cached ideas changed.
     */
    private fun syncIdeasLocked(accessToken: String, broadcastIfChanged: Boolean): Boolean {
        val sid = ensureSpreadsheetMetadata(accessToken)
        val localAtStart = loadCachedIdeas()
        val base = loadSyncedIdeas()
        val wasDirty = ideasDirty

        val (remoteIdeas, remoteRowCount) = GoogleSheetsClient.fetchIdeas(
            accessToken = accessToken,
            spreadsheetId = sid,
            ideasSheetTitle = ideasSheetTitle
        )
        val merged = SyncMerger.mergeIdeas(base, localAtStart, remoteIdeas)
        val needsWrite = wasDirty || !SyncMerger.sameIdeaListContent(merged, remoteIdeas)
        val finalRowCount = if (needsWrite) {
            GoogleSheetsClient.saveIdeas(
                accessToken = accessToken,
                spreadsheetId = sid,
                ideasSheetTitle = ideasSheetTitle,
                ideas = merged,
                prevRowCount = maxOf(ideasRowCount, remoteRowCount)
            )
        } else {
            remoteRowCount
        }
        ideasRowCount = finalRowCount
        saveSyncedIdeas(merged)
        lastSyncMillis = System.currentTimeMillis()

        val current = loadCachedIdeas()
        return if (SyncMerger.sameIdeaListContent(current, localAtStart)) {
            ideasDirty = false
            val changed = !SyncMerger.sameIdeaListContent(merged, localAtStart)
            if (changed) {
                saveCachedIdeas(merged, markDirty = false, broadcast = broadcastIfChanged)
            }
            changed
        } else {
            val reconciled = SyncMerger.mergeIdeas(localAtStart, current, merged)
            saveCachedIdeas(reconciled, markDirty = true, broadcast = broadcastIfChanged)
            true
        }
    }

    private fun syncHabitsLocked(accessToken: String, broadcastIfChanged: Boolean): Boolean {
        val sid = ensureSpreadsheetMetadata(accessToken)
        val localAtStart = loadCachedHabits()
        val base = loadSyncedHabits()
        val wasDirty = habitsDirty

        val (remoteHabits, remoteRowCount) = try {
            GoogleSheetsClient.fetchHabits(
                accessToken = accessToken,
                spreadsheetId = sid,
                habitsSheetTitle = habitsSheetTitle
            )
        } catch (_: Exception) {
            emptyList<HabitStack>() to 1
        }
        val merged = SyncMerger.mergeHabits(base, localAtStart, remoteHabits)
        val needsWrite = wasDirty || !SyncMerger.sameHabitListContent(merged, remoteHabits)
        val finalRowCount = if (needsWrite) {
            GoogleSheetsClient.saveHabits(
                accessToken = accessToken,
                spreadsheetId = sid,
                habitsSheetTitle = habitsSheetTitle,
                habits = merged,
                prevRowCount = maxOf(habitsRowCount, remoteRowCount)
            )
        } else {
            remoteRowCount
        }
        habitsRowCount = finalRowCount
        saveSyncedHabits(merged)
        lastSyncMillis = System.currentTimeMillis()

        val current = loadCachedHabits()
        return if (SyncMerger.sameHabitListContent(current, localAtStart)) {
            habitsDirty = false
            val changed = !SyncMerger.sameHabitListContent(merged, localAtStart)
            if (changed) {
                saveCachedHabits(merged, markDirty = false, broadcast = broadcastIfChanged)
            }
            changed
        } else {
            val reconciled = SyncMerger.mergeHabits(localAtStart, current, merged)
            saveCachedHabits(reconciled, markDirty = true, broadcast = broadcastIfChanged)
            true
        }
    }

    suspend fun loadFromGoogle(accessToken: String, broadcast: Boolean = true): LoadedSheet =
        syncMutex.withLock {
            val loaded = if (spreadsheetId != null && hasPendingLocalChanges()) {
                syncEntriesLocked(accessToken, broadcastIfChanged = broadcast)
                syncIdeasLocked(accessToken, broadcastIfChanged = broadcast)
                syncHabitsLocked(accessToken, broadcastIfChanged = broadcast)
                if (settingsDirty) {
                    syncSettingsLocked(accessToken)
                }
                LoadedSheet(
                    spreadsheetId = spreadsheetId ?: "",
                    sheetTitle = sheetTitle,
                    entries = loadCachedEntries(),
                    rowCount = sheetRowCount,
                    ideasSheetTitle = ideasSheetTitle,
                    ideas = loadCachedIdeas(),
                    ideasRowCount = ideasRowCount,
                    habitsSheetTitle = habitsSheetTitle,
                    habits = loadCachedHabits(),
                    habitsRowCount = habitsRowCount,
                    created = false
                )
            } else {
                loadFromGoogleLocked(accessToken, broadcast = broadcast)
            }
            LifestreamWidgetProvider.notifyDataChanged(appContext)
            AspirationalWidgetProvider.notifyDataChanged(appContext)
            loaded
        }

    suspend fun syncEntriesWithGoogle(accessToken: String, broadcastIfChanged: Boolean = false): Boolean =
        syncMutex.withLock {
            syncEntriesLocked(accessToken, broadcastIfChanged = broadcastIfChanged)
        }

    suspend fun syncIdeasWithGoogle(accessToken: String, broadcastIfChanged: Boolean = false): Boolean =
        syncMutex.withLock {
            syncIdeasLocked(accessToken, broadcastIfChanged = broadcastIfChanged)
        }

    suspend fun syncHabitsWithGoogle(accessToken: String, broadcastIfChanged: Boolean = false): Boolean =
        syncMutex.withLock {
            syncHabitsLocked(accessToken, broadcastIfChanged = broadcastIfChanged)
        }

    private fun syncSettingsLocked(accessToken: String) {
        val sid = ensureSpreadsheetMetadata(accessToken)
        val now = Instant.now().toString()
        val (remoteSettings, remoteRc) = try {
            GoogleSheetsClient.fetchSettings(accessToken, sid, settingsSheetTitle)
        } catch (_: Exception) {
            emptyMap<String, Pair<String, String>>() to 1
        }
        val merged = LinkedHashMap(remoteSettings)
        merged["ideas_panel_position"] = ideasPanelPosition to now
        merged["ideas_panel_collapsed"] = (if (ideasPanelCollapsed) "true" else "false") to now
        merged["habits_panel_collapsed"] = (if (habitsPanelCollapsed) "true" else "false") to now
        merged["theme"] = theme to now
        val newRc = GoogleSheetsClient.saveSettings(
            accessToken = accessToken,
            spreadsheetId = sid,
            settingsSheetTitle = settingsSheetTitle,
            settings = merged,
            prevRowCount = maxOf(settingsRowCount, remoteRc)
        )
        settingsRowCount = newRc
        settingsDirty = false
    }

    suspend fun syncAllWithGoogle(accessToken: String, broadcastIfChanged: Boolean = true): Boolean =
        syncMutex.withLock {
            val changed = if (spreadsheetId == null || !hasPendingLocalChanges()) {
                val prevEntries = loadCachedEntries()
                val prevIdeas = loadCachedIdeas()
                val prevHabits = loadCachedHabits()
                val loaded = loadFromGoogleLocked(accessToken, broadcast = broadcastIfChanged)
                !SyncMerger.sameEntryListContent(prevEntries, loaded.entries) ||
                    !SyncMerger.sameIdeaListContent(prevIdeas, loaded.ideas) ||
                    !SyncMerger.sameHabitListContent(prevHabits, loaded.habits)
            } else {
                val entriesChanged = syncEntriesLocked(accessToken, broadcastIfChanged = false)
                val ideasChanged = syncIdeasLocked(accessToken, broadcastIfChanged = false)
                val habitsChanged = syncHabitsLocked(accessToken, broadcastIfChanged = false)
                if (settingsDirty) {
                    syncSettingsLocked(accessToken)
                }
                val anyChanged = entriesChanged || ideasChanged || habitsChanged
                if (anyChanged && broadcastIfChanged) {
                    broadcastEntriesUpdated()
                }
                anyChanged
            }
            // Always keep notifications & both home screen widgets synced after any completed sync
            NotificationReceiver.purgeCompletedTaskNotifications(appContext, loadCachedEntries())
            LifestreamWidgetProvider.notifyDataChanged(appContext)
            AspirationalWidgetProvider.notifyDataChanged(appContext)
            changed
        }

    suspend fun syncSettingsToGoogle(
        accessToken: String,
        position: String,
        collapsed: Boolean,
        habitsCollapsed: Boolean,
        themeId: String = theme
    ) = syncMutex.withLock {
        ideasPanelPosition = if (position == "left") "left" else "right"
        ideasPanelCollapsed = collapsed
        habitsPanelCollapsed = habitsCollapsed
        theme = normalizeTheme(themeId)
        syncSettingsLocked(accessToken)
    }

    fun buildBridgeStatusJson(
        syncStatus: String = "synced",
        syncError: String? = null,
        authError: String? = null,
        offlineOverride: Boolean? = null
    ): String {
        val isOffline = offlineOverride ?: !isNetworkAvailable()
        return JSONObject().apply {
            put("offline", isOffline)
            put("pendingSync", hasPendingLocalChanges())
            put("syncStatus", syncStatus)
            put("syncError", syncError ?: JSONObject.NULL)
            put("authError", authError ?: JSONObject.NULL)
        }.toString()
    }

    fun buildBridgeStateJson(
        authStatusOverride: String? = null,
        syncStatus: String = "synced",
        syncError: String? = null,
        authError: String? = null,
        scrollToToday: Boolean = false,
        offlineOverride: Boolean? = null
    ): String {
        val mode = storageMode
        val authStatus = authStatusOverride ?: if (mode != null) "ready" else "signed-out"
        val entries = loadCachedEntries()
        val ideas = loadCachedIdeas()
        val habits = loadCachedHabits()
        val isOffline = offlineOverride ?: !isNetworkAvailable()
        val effSyncStatus = when {
            syncStatus != "synced" -> syncStatus
            mode == "google" && (isOffline || hasPendingLocalChanges()) -> "error"
            else -> syncStatus
        }
        val effSyncError = syncError ?: if (mode == "google" && isOffline) {
            "Offline — edits saved locally."
        } else if (mode == "google" && hasPendingLocalChanges()) {
            "Pending sync — will merge automatically."
        } else {
            null
        }
        return JSONObject().apply {
            if (mode != null) put("storageMode", mode)
            put("authStatus", authStatus)
            put("entries", JSONArray(Entry.listToJson(entries)))
            put("ideas", JSONArray(Idea.listToJson(ideas)))
            put("habits", JSONArray(HabitStack.listToJson(habits)))
            if (spreadsheetId != null) put("spreadsheetId", spreadsheetId)
            put("sheetTitle", sheetTitle)
            put("ideasSheetTitle", ideasSheetTitle)
            put("habitsSheetTitle", habitsSheetTitle)
            put("settingsSheetTitle", settingsSheetTitle)
            put("ideasPanelPosition", ideasPanelPosition)
            put("ideasPanelCollapsed", ideasPanelCollapsed)
            put("habitsPanelCollapsed", habitsPanelCollapsed)
            put("theme", theme)
            put("offline", isOffline)
            put("pendingSync", hasPendingLocalChanges())
            put("syncStatus", effSyncStatus)
            put("syncError", effSyncError ?: JSONObject.NULL)
            put("authError", authError ?: JSONObject.NULL)
            if (scrollToToday) put("scrollToToday", true)
        }.toString()
    }

    private fun broadcastEntriesUpdated() {
        val intent = Intent(ACTION_DATA_UPDATED).setPackage(appContext.packageName)
        appContext.sendBroadcast(intent)
    }

    companion object {
        private val syncMutex = Mutex()
        private const val PREFS_NAME = "lifestream_store"
        private const val KEY_STORAGE_MODE = "storage_mode"
        private const val KEY_SPREADSHEET_ID = "spreadsheet_id"
        private const val KEY_SHEET_TITLE = "sheet_title"
        private const val KEY_SHEET_ROW_COUNT = "sheet_row_count"
        private const val KEY_IDEAS_SHEET_TITLE = "ideas_sheet_title"
        private const val KEY_IDEAS_ROW_COUNT = "ideas_row_count"
        private const val KEY_HABITS_SHEET_TITLE = "habits_sheet_title"
        private const val KEY_HABITS_ROW_COUNT = "habits_row_count"
        private const val KEY_SETTINGS_SHEET_TITLE = "settings_sheet_title"
        private const val KEY_SETTINGS_ROW_COUNT = "settings_row_count"
        private const val KEY_IDEAS_PANEL_POSITION = "ideas_panel_position"
        private const val KEY_IDEAS_PANEL_COLLAPSED = "ideas_panel_collapsed"
        private const val KEY_HABITS_PANEL_COLLAPSED = "habits_panel_collapsed"
        private const val KEY_THEME = "theme"
        private val VALID_THEMES = setOf("air", "roots", "ocean", "terminal", "forest")

        fun normalizeTheme(raw: String?): String {
            val s = raw?.trim()?.lowercase() ?: ""
            return if (s in VALID_THEMES) s else "air"
        }
        private const val KEY_LAST_SYNC_MILLIS = "last_sync_millis"
        private const val KEY_ENTRIES_JSON = "entries_json"
        private const val KEY_SYNCED_ENTRIES_JSON = "synced_entries_json"
        private const val KEY_IDEAS_JSON = "ideas_json"
        private const val KEY_SYNCED_IDEAS_JSON = "synced_ideas_json"
        private const val KEY_HABITS_JSON = "habits_json"
        private const val KEY_SYNCED_HABITS_JSON = "synced_habits_json"
        private const val KEY_ENTRIES_DIRTY = "entries_dirty"
        private const val KEY_IDEAS_DIRTY = "ideas_dirty"
        private const val KEY_HABITS_DIRTY = "habits_dirty"
        private const val KEY_SETTINGS_DIRTY = "settings_dirty"
        private const val KEY_HIDE_COMPLETED = "hide_completed"
        private const val KEY_EVENT_LEAD_MINUTES = "event_lead_minutes"
        private const val KEY_TASK_NOTIFY_HOUR = "task_notify_hour"
        private const val KEY_TASK_NOTIFY_MINUTE = "task_notify_minute"
        private const val KEY_WIDGET_SHOW_PAST_OBS = "widget_show_past_obs"
        private const val KEY_WIDGET_PAST_OBS_COUNT = "widget_past_obs_count"

        const val ACTION_DATA_UPDATED = "com.lifestream.app.ACTION_DATA_UPDATED"
    }
}
