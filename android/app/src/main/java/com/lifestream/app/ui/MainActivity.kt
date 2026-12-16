package com.lifestream.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import com.lifestream.app.R
import com.lifestream.app.data.AuthOutcome
import com.lifestream.app.data.Entry
import com.lifestream.app.data.GoogleApiException
import com.lifestream.app.data.GoogleAuthManager
import com.lifestream.app.data.GoogleSheetsClient
import com.lifestream.app.data.Idea
import com.lifestream.app.data.LifestreamRepository
import com.lifestream.app.data.ResolutionOutcome
import com.lifestream.app.notifications.NotificationReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var repo: LifestreamRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var webReady = false
    private var lastResumeSyncAt = 0L
    private var entriesSyncInFlight = false
    private var entriesSyncPending = false
    private var ideasSyncInFlight = false
    private var ideasSyncPending = false
    private var pendingSelectEntryId: String? = null
    private var pendingOpenComposer = false
    private var pendingOpenIdeas = false
    private var pendingSelectIdeaId: String? = null
    private var pendingOpenIdeaComposer = false
    private var cachedTasksToken: String? = null
    private var cachedCalendarToken: String? = null

    private val authResolutionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        when (val parsed = GoogleAuthManager.parseResolutionResult(this, result.resultCode, result.data)) {
            is ResolutionOutcome.Authorized -> loadSheetWithToken(parsed.accessToken)
            is ResolutionOutcome.Failed -> {
                pushStateToWeb(authStatusOverride = "signed-out", authError = parsed.message)
            }
        }
    }

    private val tasksAuthResolutionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        when (val parsed = GoogleAuthManager.parseResolutionResult(this, result.resultCode, result.data)) {
            is ResolutionOutcome.Authorized -> {
                cachedTasksToken = parsed.accessToken
                fetchGoogleTaskListsWithToken(parsed.accessToken)
            }
            is ResolutionOutcome.Failed -> {
                pushTasksErrorToWeb(parsed.message)
            }
        }
    }

    private val calendarAuthResolutionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        when (val parsed = GoogleAuthManager.parseResolutionResult(this, result.resultCode, result.data)) {
            is ResolutionOutcome.Authorized -> {
                cachedCalendarToken = parsed.accessToken
                fetchGoogleCalendarsWithToken(parsed.accessToken)
            }
            is ResolutionOutcome.Failed -> {
                pushCalendarErrorToWeb(parsed.message)
            }
        }
    }

    private var pendingSendAllLeadMinutes: Int? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pendingLead = pendingSendAllLeadMinutes
        pendingSendAllLeadMinutes = null
        if (granted && pendingLead != null) {
            dispatchAllTodayNotifications(pendingLead)
        }
    }

    private val dataUpdatedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (webReady) {
                pushStateToWeb(scrollToToday = false)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = LifestreamRepository(applicationContext)
        captureLaunchExtras(intent)
        requestNotificationPermissionIfNeeded()

        val rootContainer = findViewById<View>(R.id.root_container)
        webView = findViewById(R.id.web_view)

        // Handle system bars + soft keyboard (IME) insets properly on Android 15+/16 edge-to-edge
        // so the WebView resizes above the keyboard and scrolls the focused editor into view.
        var lastImeVisible = false
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val combined = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(combined.left, combined.top, combined.right, combined.bottom)

            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (imeVisible && !lastImeVisible && webReady) {
                webView.postDelayed({
                    webView.evaluateJavascript(
                        "window.lifestreamBridge && window.lifestreamBridge.scrollFocusedIntoView();",
                        null
                    )
                }, 120)
            }
            lastImeVisible = imeVisible
            WindowInsetsCompat.CONSUMED
        }
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
        }

        webView.addJavascriptInterface(AndroidJsBridge(), "LifestreamAndroid")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == "appassets.androidplatform.net") {
                    return false
                }
                // Open external links (like the Lifestream Google Sheet) in the browser/Sheets app
                startActivity(Intent(Intent.ACTION_VIEW, url))
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                webReady = true
                pushStateToWeb(scrollToToday = true)
                flushPendingDeepLinks()
            }
        }

        webView.loadUrl("https://appassets.androidplatform.net/assets/web/index.html?android=1")
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(LifestreamRepository.ACTION_DATA_UPDATED)
        ContextCompat.registerReceiver(this, dataUpdatedReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (webReady) {
            pushStateToWeb(scrollToToday = false)
        }
        // Always pull/merge fresh Google Sheet changes when returning to the app
        // (with a tiny 2s debounce to avoid double-syncing during cold start).
        val nowMs = System.currentTimeMillis()
        if (repo.storageMode == "google" && nowMs - lastResumeSyncAt > 2_000L) {
            lastResumeSyncAt = nowMs
            scope.launch {
                val token = GoogleAuthManager.getAccessTokenSilently(this@MainActivity)
                if (token != null) {
                    try {
                        withContext(Dispatchers.IO) {
                            repo.syncAllWithGoogle(token, broadcastIfChanged = false)
                        }
                        if (webReady) pushStateToWeb(syncStatus = "synced", scrollToToday = false)
                    } catch (_: Exception) {
                        // Ignore transient offline refresh failure on resume
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(dataUpdatedReceiver)
        } catch (_: IllegalArgumentException) {
            // already unregistered
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureLaunchExtras(intent)
        if (webReady) {
            flushPendingDeepLinks()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun captureLaunchExtras(intent: Intent?) {
        if (intent == null) return
        val selectId = intent.getStringExtra(EXTRA_SELECT_ENTRY_ID)
        if (!selectId.isNullOrBlank()) {
            pendingSelectEntryId = selectId
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_COMPOSER, false)) {
            pendingOpenComposer = true
        }
        val selectIdeaId = intent.getStringExtra(EXTRA_SELECT_IDEA_ID)
        if (!selectIdeaId.isNullOrBlank()) {
            pendingSelectIdeaId = selectIdeaId
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_IDEA_COMPOSER, false)) {
            pendingOpenIdeaComposer = true
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_IDEAS, false)) {
            pendingOpenIdeas = true
        }
    }

    private fun flushPendingDeepLinks() {
        if (repo.storageMode == null) return
        val entryId = pendingSelectEntryId
        val ideaId = pendingSelectIdeaId
        when {
            !ideaId.isNullOrBlank() -> {
                pendingSelectIdeaId = null
                pendingOpenIdeas = false
                val quoted = JSONObject.quote(ideaId)
                webView.evaluateJavascript("window.lifestreamBridge && window.lifestreamBridge.selectIdea($quoted);", null)
            }
            pendingOpenIdeaComposer -> {
                pendingOpenIdeaComposer = false
                pendingOpenIdeas = false
                webView.evaluateJavascript("window.lifestreamBridge && window.lifestreamBridge.openIdeaComposer();", null)
            }
            pendingOpenIdeas -> {
                pendingOpenIdeas = false
                webView.evaluateJavascript("window.lifestreamBridge && window.lifestreamBridge.openIdeas();", null)
            }
            !entryId.isNullOrBlank() -> {
                pendingSelectEntryId = null
                val quoted = JSONObject.quote(entryId)
                webView.evaluateJavascript("window.lifestreamBridge && window.lifestreamBridge.selectEntry($quoted);", null)
            }
            pendingOpenComposer -> {
                pendingOpenComposer = false
                webView.evaluateJavascript("window.lifestreamBridge && window.lifestreamBridge.openComposer('', 'observation');", null)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun pushStateToWeb(
        authStatusOverride: String? = null,
        syncStatus: String = "synced",
        syncError: String? = null,
        authError: String? = null,
        scrollToToday: Boolean = false
    ) {
        val json = repo.buildBridgeStateJson(
            authStatusOverride = authStatusOverride,
            syncStatus = syncStatus,
            syncError = syncError,
            authError = authError,
            scrollToToday = scrollToToday
        )
        val quoted = JSONObject.quote(json)
        runOnUiThread {
            webView.evaluateJavascript(
                "window.lifestreamBridge && window.lifestreamBridge.receiveState($quoted);",
                null
            )
        }
    }

    private fun pushStatusToWeb(
        syncStatus: String = "synced",
        syncError: String? = null,
        authError: String? = null
    ) {
        val json = repo.buildBridgeStatusJson(
            syncStatus = syncStatus,
            syncError = syncError,
            authError = authError
        )
        val quoted = JSONObject.quote(json)
        runOnUiThread {
            webView.evaluateJavascript(
                "window.lifestreamBridge && window.lifestreamBridge.receiveState($quoted);",
                null
            )
        }
    }

    private fun startGoogleSignIn() {
        scope.launch {
            try {
                when (val outcome = GoogleAuthManager.authorize(this@MainActivity)) {
                    is AuthOutcome.Authorized -> loadSheetWithToken(outcome.accessToken)
                    is AuthOutcome.NeedsResolution -> {
                        val req = IntentSenderRequest.Builder(outcome.pendingIntent.intentSender).build()
                        authResolutionLauncher.launch(req)
                    }
                }
            } catch (e: Exception) {
                pushStateToWeb(
                    authStatusOverride = "signed-out",
                    authError = GoogleAuthManager.formatAuthException(this@MainActivity, e)
                )
            }
        }
    }

    private fun dispatchAllTodayNotifications(leadMinutes: Int = repo.getSettings().eventLeadMinutes) {
        if (!NotificationReceiver.hasNotificationPermission(this)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pendingSendAllLeadMinutes = leadMinutes
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                Toast.makeText(this, "Please allow notifications to test alerts", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val (eventCount, taskCount) = NotificationReceiver.sendAllTodayNotifications(
            context = this,
            entries = repo.loadCachedEntries(),
            leadMinutes = leadMinutes,
            includeFallbackSamples = true
        )
        Toast.makeText(
            this,
            "Sent $eventCount event & $taskCount task notification(s)",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun loadSheetWithToken(accessToken: String) {
        pushStateToWeb(authStatusOverride = "loading-sheet", syncStatus = "saving")
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    repo.loadFromGoogle(accessToken, broadcast = false)
                }
                lastResumeSyncAt = System.currentTimeMillis()
                pushStateToWeb(authStatusOverride = "ready", syncStatus = "synced", scrollToToday = true)
                flushPendingDeepLinks()
            } catch (e: Exception) {
                pushStateToWeb(
                    authStatusOverride = if (repo.storageMode == "google") "ready" else "signed-out",
                    syncStatus = "error",
                    syncError = e.message,
                    authError = e.message ?: "Failed to load Lifestream Google Sheet."
                )
            }
        }
    }

    private fun syncEntriesToGoogle() {
        if (entriesSyncInFlight) {
            entriesSyncPending = true
            return
        }
        entriesSyncInFlight = true
        entriesSyncPending = false
        scope.launch {
            try {
                val token = GoogleAuthManager.getAccessTokenSilently(this@MainActivity)
                if (token == null) {
                    entriesSyncInFlight = false
                    entriesSyncPending = false
                    pushStatusToWeb(syncStatus = "error", syncError = "Session expired — please sign in again.")
                    return@launch
                }
                val mergedChanged = withContext(Dispatchers.IO) {
                    repo.syncEntriesWithGoogle(token, broadcastIfChanged = false)
                }
                val needsAnotherPass = entriesSyncPending || repo.entriesDirty
                entriesSyncInFlight = false
                entriesSyncPending = false
                if (mergedChanged) {
                    pushStateToWeb(
                        syncStatus = if (needsAnotherPass) "saving" else "synced",
                        scrollToToday = false
                    )
                } else if (!needsAnotherPass) {
                    pushStatusToWeb(syncStatus = "synced")
                }
                if (needsAnotherPass) {
                    syncEntriesToGoogle()
                }
            } catch (e: GoogleApiException) {
                entriesSyncInFlight = false
                entriesSyncPending = false
                pushStatusToWeb(syncStatus = "error", syncError = e.message)
            } catch (e: Exception) {
                entriesSyncInFlight = false
                entriesSyncPending = false
                pushStatusToWeb(syncStatus = "error", syncError = e.message ?: "Failed to save to Google Sheets.")
            }
        }
    }

    private fun syncIdeasToGoogle() {
        if (ideasSyncInFlight) {
            ideasSyncPending = true
            return
        }
        ideasSyncInFlight = true
        ideasSyncPending = false
        scope.launch {
            try {
                val token = GoogleAuthManager.getAccessTokenSilently(this@MainActivity)
                if (token == null) {
                    ideasSyncInFlight = false
                    ideasSyncPending = false
                    pushStatusToWeb(syncStatus = "error", syncError = "Session expired — please sign in again.")
                    return@launch
                }
                val mergedChanged = withContext(Dispatchers.IO) {
                    repo.syncIdeasWithGoogle(token, broadcastIfChanged = false)
                }
                val needsAnotherPass = ideasSyncPending || repo.ideasDirty
                ideasSyncInFlight = false
                ideasSyncPending = false
                if (mergedChanged) {
                    pushStateToWeb(
                        syncStatus = if (needsAnotherPass) "saving" else "synced",
                        scrollToToday = false
                    )
                } else if (!needsAnotherPass) {
                    pushStatusToWeb(syncStatus = "synced")
                }
                if (needsAnotherPass) {
                    syncIdeasToGoogle()
                }
            } catch (e: GoogleApiException) {
                ideasSyncInFlight = false
                ideasSyncPending = false
                pushStatusToWeb(syncStatus = "error", syncError = e.message)
            } catch (e: Exception) {
                ideasSyncInFlight = false
                ideasSyncPending = false
                pushStatusToWeb(syncStatus = "error", syncError = e.message ?: "Failed to save Aspirational ideas to Google Sheets.")
            }
        }
    }

    fun triggerManualRefresh() {
        if (repo.storageMode != "google") {
            pushStateToWeb(syncStatus = "synced")
            return
        }
        pushStateToWeb(syncStatus = "saving")
        scope.launch {
            val token = GoogleAuthManager.getAccessTokenSilently(this@MainActivity)
            if (token != null) {
                loadSheetWithToken(token)
            } else {
                startGoogleSignIn()
            }
        }
    }

    private inner class AndroidJsBridge {
        @JavascriptInterface
        fun requestInitialState() {
            runOnUiThread {
                webReady = true
                pushStateToWeb(scrollToToday = true)
                flushPendingDeepLinks()
            }
        }

        @JavascriptInterface
        fun signInWithGoogle() {
            runOnUiThread { startGoogleSignIn() }
        }

        @JavascriptInterface
        fun signOut() {
            runOnUiThread {
                repo.signOut()
                pushStateToWeb(authStatusOverride = "signed-out")
            }
        }

        @JavascriptInterface
        fun enterDemoMode() {
            runOnUiThread {
                repo.enterDemoMode()
                pushStateToWeb(authStatusOverride = "ready", syncStatus = "synced", scrollToToday = true)
                flushPendingDeepLinks()
            }
        }

        @JavascriptInterface
        fun saveEntries(entriesJson: String) {
            val parsed = try {
                Entry.listFromJson(entriesJson)
            } catch (_: Exception) {
                return
            }
            val isGoogle = repo.storageMode == "google"
            repo.saveCachedEntries(parsed, markDirty = isGoogle, broadcast = false)
            if (isGoogle) {
                runOnUiThread { syncEntriesToGoogle() }
            } else {
                pushStatusToWeb(syncStatus = "synced")
            }
        }

        @JavascriptInterface
        fun saveIdeas(ideasJson: String) {
            val parsed = try {
                Idea.listFromJson(ideasJson)
            } catch (_: Exception) {
                return
            }
            val isGoogle = repo.storageMode == "google"
            repo.saveCachedIdeas(parsed, markDirty = isGoogle, broadcast = false)
            if (isGoogle) {
                runOnUiThread { syncIdeasToGoogle() }
            } else {
                pushStatusToWeb(syncStatus = "synced")
            }
        }

        @JavascriptInterface
        fun saveSettings(settingsJson: String) {
            val obj = try {
                JSONObject(settingsJson)
            } catch (_: Exception) {
                return
            }
            val pos = if (obj.optString("ideasPanelPosition", "right") == "left") "left" else "right"
            val collapsed = obj.optBoolean("ideasPanelCollapsed", false)
            repo.ideasPanelPosition = pos
            repo.ideasPanelCollapsed = collapsed
            if (repo.storageMode == "google") {
                scope.launch {
                    val token = GoogleAuthManager.getAccessTokenSilently(this@MainActivity) ?: return@launch
                    try {
                        withContext(Dispatchers.IO) {
                            repo.syncSettingsToGoogle(token, pos, collapsed)
                        }
                    } catch (_: Exception) {
                        // Best-effort settings sync
                    }
                }
            }
        }

        @JavascriptInterface
        fun refreshFromSheets() {
            runOnUiThread { triggerManualRefresh() }
        }

        @JavascriptInterface
        fun setHideCompleted(hide: Boolean) {
            repo.hideCompleted = hide
        }

        @JavascriptInterface
        fun openSettings() {
            runOnUiThread {
                SettingsDialog.show(
                    context = this@MainActivity,
                    repo = repo,
                    onTestAllNotifications = { leadMinutes ->
                        dispatchAllTodayNotifications(leadMinutes)
                    },
                    onSyncNow = { triggerManualRefresh() }
                )
            }
        }

        @JavascriptInterface
        fun sendAllTodayNotifications() {
            runOnUiThread { dispatchAllTodayNotifications() }
        }

        @JavascriptInterface
        fun loadGoogleTaskLists() {
            runOnUiThread { startGoogleTasksLoadLists() }
        }

        @JavascriptInterface
        fun importGoogleTasks(listId: String, listName: String, includeCompleted: Boolean) {
            runOnUiThread { runGoogleTasksImport(listId, listName, includeCompleted) }
        }

        @JavascriptInterface
        fun loadGoogleCalendars() {
            runOnUiThread { startGoogleCalendarLoadList() }
        }

        @JavascriptInterface
        fun importGoogleCalendarEvents(calendarId: String, calendarName: String, rangeMinDate: String) {
            runOnUiThread { runGoogleCalendarImport(calendarId, calendarName, rangeMinDate) }
        }
    }

    private fun pushTasksErrorToWeb(message: String) {
        val quoted = JSONObject.quote(message)
        runOnUiThread {
            webView.evaluateJavascript(
                "window.lifestreamBridge && window.lifestreamBridge.receiveTasksError($quoted);",
                null
            )
        }
    }

    private fun startGoogleTasksLoadLists() {
        scope.launch {
            try {
                when (val outcome = GoogleAuthManager.authorizeTasks(this@MainActivity)) {
                    is AuthOutcome.Authorized -> {
                        cachedTasksToken = outcome.accessToken
                        fetchGoogleTaskListsWithToken(outcome.accessToken)
                    }
                    is AuthOutcome.NeedsResolution -> {
                        val req = IntentSenderRequest.Builder(outcome.pendingIntent.intentSender).build()
                        tasksAuthResolutionLauncher.launch(req)
                    }
                }
            } catch (e: Exception) {
                pushTasksErrorToWeb(GoogleAuthManager.formatAuthException(this@MainActivity, e))
            }
        }
    }

    private fun fetchGoogleTaskListsWithToken(token: String) {
        scope.launch {
            try {
                val listsJson = withContext(Dispatchers.IO) {
                    GoogleSheetsClient.fetchTaskListsJson(token)
                }
                val quoted = JSONObject.quote(listsJson)
                webView.evaluateJavascript(
                    "window.lifestreamBridge && window.lifestreamBridge.receiveTaskLists($quoted);",
                    null
                )
            } catch (e: Exception) {
                pushTasksErrorToWeb(e.message ?: "Failed to load Google Task lists.")
            }
        }
    }

    private fun runGoogleTasksImport(listId: String, listName: String, includeCompleted: Boolean) {
        val token = cachedTasksToken
        if (token.isNullOrBlank()) {
            pushTasksErrorToWeb("Google Tasks authorization expired. Please retry.")
            return
        }
        scope.launch {
            try {
                val tasksJson = withContext(Dispatchers.IO) {
                    GoogleSheetsClient.fetchTasksInListJson(token, listId, includeCompleted)
                }
                val qTasks = JSONObject.quote(tasksJson)
                val qName = JSONObject.quote(listName)
                webView.evaluateJavascript(
                    "window.lifestreamBridge && window.lifestreamBridge.receiveImportedTasks($qTasks, $qName, $includeCompleted);",
                    null
                )
            } catch (e: Exception) {
                pushTasksErrorToWeb(e.message ?: "Failed to import tasks from Google Tasks.")
            }
        }
    }

    private fun pushCalendarErrorToWeb(message: String) {
        val quoted = JSONObject.quote(message)
        runOnUiThread {
            webView.evaluateJavascript(
                "window.lifestreamBridge && window.lifestreamBridge.receiveCalendarError($quoted);",
                null
            )
        }
    }

    private fun startGoogleCalendarLoadList() {
        scope.launch {
            try {
                when (val outcome = GoogleAuthManager.authorizeCalendar(this@MainActivity)) {
                    is AuthOutcome.Authorized -> {
                        cachedCalendarToken = outcome.accessToken
                        fetchGoogleCalendarsWithToken(outcome.accessToken)
                    }
                    is AuthOutcome.NeedsResolution -> {
                        val req = IntentSenderRequest.Builder(outcome.pendingIntent.intentSender).build()
                        calendarAuthResolutionLauncher.launch(req)
                    }
                }
            } catch (e: Exception) {
                pushCalendarErrorToWeb(GoogleAuthManager.formatAuthException(this@MainActivity, e))
            }
        }
    }

    private fun fetchGoogleCalendarsWithToken(token: String) {
        scope.launch {
            try {
                val calsJson = withContext(Dispatchers.IO) {
                    GoogleSheetsClient.fetchCalendarListJson(token)
                }
                val quoted = JSONObject.quote(calsJson)
                webView.evaluateJavascript(
                    "window.lifestreamBridge && window.lifestreamBridge.receiveCalendarList($quoted);",
                    null
                )
            } catch (e: Exception) {
                pushCalendarErrorToWeb(e.message ?: "Failed to load Google Calendars.")
            }
        }
    }

    private fun runGoogleCalendarImport(calendarId: String, calendarName: String, rangeMinDate: String) {
        val token = cachedCalendarToken
        if (token.isNullOrBlank()) {
            pushCalendarErrorToWeb("Google Calendar authorization expired. Please retry.")
            return
        }
        scope.launch {
            try {
                val eventsJson = withContext(Dispatchers.IO) {
                    GoogleSheetsClient.fetchCalendarEventsJson(
                        token,
                        calendarId,
                        rangeMinDate.takeIf { it.isNotBlank() }
                    )
                }
                val qEvents = JSONObject.quote(eventsJson)
                val qName = JSONObject.quote(calendarName)
                val qMin = JSONObject.quote(rangeMinDate)
                webView.evaluateJavascript(
                    "window.lifestreamBridge && window.lifestreamBridge.receiveImportedCalendarEvents($qEvents, $qName, $qMin);",
                    null
                )
            } catch (e: Exception) {
                pushCalendarErrorToWeb(e.message ?: "Failed to import events from Google Calendar.")
            }
        }
    }

    companion object {
        const val EXTRA_SELECT_ENTRY_ID = "select_entry_id"
        const val EXTRA_OPEN_COMPOSER = "open_composer"
        const val EXTRA_OPEN_IDEAS = "open_ideas"
        const val EXTRA_SELECT_IDEA_ID = "select_idea_id"
        const val EXTRA_OPEN_IDEA_COMPOSER = "open_idea_composer"
    }
}
