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
    private var pendingSelectEntryId: String? = null
    private var pendingOpenComposer = false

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
    }

    private fun flushPendingDeepLinks() {
        if (repo.storageMode == null) return
        val entryId = pendingSelectEntryId
        if (!entryId.isNullOrBlank()) {
            pendingSelectEntryId = null
            val quoted = JSONObject.quote(entryId)
            webView.evaluateJavascript("window.lifestreamBridge && window.lifestreamBridge.selectEntry($quoted);", null)
        } else if (pendingOpenComposer) {
            pendingOpenComposer = false
            webView.evaluateJavascript("window.lifestreamBridge && window.lifestreamBridge.openComposer('', 'observation');", null)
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
                    repo.loadFromGoogle(accessToken)
                }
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

    private fun syncEntriesToGoogle(entries: List<Entry>) {
        scope.launch {
            try {
                val token = GoogleAuthManager.getAccessTokenSilently(this@MainActivity)
                if (token == null) {
                    pushStateToWeb(syncStatus = "error", syncError = "Session expired — please sign in again.")
                    return@launch
                }
                withContext(Dispatchers.IO) {
                    repo.pushToGoogle(token, entries)
                }
                pushStateToWeb(syncStatus = "synced")
            } catch (e: GoogleApiException) {
                pushStateToWeb(syncStatus = "error", syncError = e.message)
            } catch (e: Exception) {
                pushStateToWeb(syncStatus = "error", syncError = e.message ?: "Failed to save to Google Sheets.")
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
            repo.saveCachedEntries(parsed)
            if (repo.storageMode == "google") {
                runOnUiThread { syncEntriesToGoogle(parsed) }
            } else {
                pushStateToWeb(syncStatus = "synced")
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
    }

    companion object {
        const val EXTRA_SELECT_ENTRY_ID = "select_entry_id"
        const val EXTRA_OPEN_COMPOSER = "open_composer"
    }
}
