package com.lifestream.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.lifestream.app.R
import com.lifestream.app.data.LifestreamRepository
import com.lifestream.app.notifications.NotificationReceiver
import com.lifestream.app.notifications.SyncWorker
import com.lifestream.app.ui.MainActivity

/**
 * Interactive home screen schedule widget modeled after the Google Calendar schedule widget.
 * Supports scrolling through upcoming days, checking off tasks directly from the home screen,
 * opening individual entries, adding new entries, and refreshing from Google Sheets.
 */
class LifestreamWidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        SyncWorker.schedulePeriodicSync(context)
        val repo = LifestreamRepository(context)
        if (repo.storageMode == "google") {
            SyncWorker.enqueueImmediatePull(context)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        SyncWorker.schedulePeriodicSync(context)
        val repo = LifestreamRepository(context)
        if (repo.storageMode == "google") {
            if (repo.hasPendingLocalChanges()) {
                SyncWorker.enqueueImmediateUpload(context)
            } else if (System.currentTimeMillis() - repo.lastSyncMillis > 60_000L) {
                SyncWorker.enqueueImmediatePull(context)
            }
        }
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_ITEM_CLICK -> {
                val itemAction = intent.getStringExtra(EXTRA_ITEM_ACTION)
                val entryId = intent.getStringExtra(EXTRA_ENTRY_ID)
                val occurrenceDate = intent.getStringExtra(EXTRA_OCCURRENCE_DATE)
                when (itemAction) {
                    ITEM_ACTION_TOGGLE_TASK -> {
                        if (!entryId.isNullOrBlank()) {
                            LifestreamRepository(context).toggleTaskCompleted(
                                entryId = entryId,
                                occurrenceDate = occurrenceDate
                            )
                        }
                    }

                    ITEM_ACTION_OPEN_ENTRY -> {
                        val openIntent = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            if (!entryId.isNullOrBlank()) {
                                putExtra(MainActivity.EXTRA_SELECT_ENTRY_ID, entryId)
                            }
                        }
                        context.startActivity(openIntent)
                    }
                }
            }

            ACTION_REFRESH -> {
                val repo = LifestreamRepository(context)
                if (repo.storageMode == "google" && repo.isNetworkAvailable()) {
                    // Sync fresh sheet state first, then resend any dismissed daily/overdue notifications
                    SyncWorker.enqueueImmediatePull(context, resendNotifications = true)
                } else {
                    if (repo.storageMode == "google") {
                        SyncWorker.enqueueImmediatePull(context, resendNotifications = true)
                    }
                    NotificationReceiver.resendActiveTaskNotifications(context, repo.loadCachedEntries())
                }
                notifyDataChanged(context)
            }

            ACTION_TOGGLE_PAST_OBS -> {
                val repo = LifestreamRepository(context)
                repo.widgetShowPastObservations = !repo.widgetShowPastObservations
            }
        }
    }

    companion object {
        const val ACTION_ITEM_CLICK = "com.lifestream.app.WIDGET_ACTION_ITEM_CLICK"
        const val ACTION_REFRESH = "com.lifestream.app.WIDGET_ACTION_REFRESH"
        const val ACTION_TOGGLE_PAST_OBS = "com.lifestream.app.WIDGET_ACTION_TOGGLE_PAST_OBS"
        const val EXTRA_ITEM_ACTION = "item_action"
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_OCCURRENCE_DATE = "occurrence_date"
        const val ITEM_ACTION_TOGGLE_TASK = "toggle_task"
        const val ITEM_ACTION_OPEN_ENTRY = "open_entry"

        fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_lifestream)

            // Bind scrollable schedule RemoteViewsService
            val serviceIntent = Intent(context, LifestreamWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.widget_list, serviceIntent)
            views.setEmptyView(R.id.widget_list, R.id.widget_empty)

            // Header title -> opens app
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                1001,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_title, openAppPi)
            views.setOnClickPendingIntent(R.id.widget_empty, openAppPi)

            // Header "+" -> opens app directly into New Entry composer
            val addIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_COMPOSER, true)
            }
            val addPi = PendingIntent.getActivity(
                context,
                1002,
                addIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_add, addPi)

            // Header refresh -> syncs from Google Sheets & reloads list
            val refreshIntent = Intent(context, LifestreamWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                1003,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_refresh, refreshPi)

            // Header "Obs" toggle -> toggles showing last N observations before today above tasks
            val repo = LifestreamRepository(context)
            val showPastObs = repo.widgetShowPastObservations
            val toggleObsIntent = Intent(context, LifestreamWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_PAST_OBS
            }
            val toggleObsPi = PendingIntent.getBroadcast(
                context,
                1005,
                toggleObsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_btn_toggle_obs, toggleObsPi)
            views.setInt(
                R.id.widget_btn_toggle_obs,
                "setBackgroundResource",
                if (showPastObs) R.drawable.widget_obs_pill else R.drawable.widget_toggle_off
            )
            views.setTextColor(
                R.id.widget_btn_toggle_obs,
                ContextCompat.getColor(
                    context,
                    if (showPastObs) R.color.obs_color else R.color.text_secondary
                )
            )

            // List item click template (explicit intent + MUTABLE so fill-in intents merge extras)
            val templateIntent = Intent(context, LifestreamWidgetProvider::class.java).apply {
                action = ACTION_ITEM_CLICK
            }
            val templateFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val templatePi = PendingIntent.getBroadcast(context, 1004, templateIntent, templateFlags)
            views.setPendingIntentTemplate(R.id.widget_list, templatePi)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun notifyDataChanged(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, LifestreamWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isNotEmpty()) {
                for (id in ids) {
                    updateWidget(context, manager, id)
                }
                @Suppress("DEPRECATION")
                manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
            }
        }
    }
}
