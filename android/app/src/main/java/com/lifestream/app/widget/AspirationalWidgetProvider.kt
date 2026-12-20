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
import com.lifestream.app.R
import com.lifestream.app.data.LifestreamRepository
import com.lifestream.app.notifications.SyncWorker
import com.lifestream.app.ui.MainActivity

/**
 * Separate home screen widget displaying the manually ordered Aspirational project ideas list,
 * styled distinctly by project size (Small, Medium, Large, XL).
 */
class AspirationalWidgetProvider : AppWidgetProvider() {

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
                val ideaId = intent.getStringExtra(EXTRA_IDEA_ID)
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(MainActivity.EXTRA_OPEN_IDEAS, true)
                    if (!ideaId.isNullOrBlank()) {
                        putExtra(MainActivity.EXTRA_SELECT_IDEA_ID, ideaId)
                    }
                }
                context.startActivity(openIntent)
            }

            ACTION_REFRESH -> {
                val repo = LifestreamRepository(context)
                if (repo.storageMode == "google") {
                    SyncWorker.enqueueImmediatePull(context)
                }
                notifyDataChanged(context)
            }
        }
    }

    companion object {
        const val ACTION_ITEM_CLICK = "com.lifestream.app.ASPIRATIONAL_WIDGET_ITEM_CLICK"
        const val ACTION_REFRESH = "com.lifestream.app.ASPIRATIONAL_WIDGET_REFRESH"
        const val EXTRA_IDEA_ID = "idea_id"

        fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_aspirational)

            val serviceIntent = Intent(context, AspirationalWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.aspirational_widget_list, serviceIntent)
            views.setEmptyView(R.id.aspirational_widget_list, R.id.aspirational_widget_empty)

            // Header title -> opens app straight to Aspirational pane
            val openIdeasIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_IDEAS, true)
            }
            val openIdeasPi = PendingIntent.getActivity(
                context,
                2001,
                openIdeasIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.aspirational_widget_title, openIdeasPi)
            views.setOnClickPendingIntent(R.id.aspirational_widget_empty, openIdeasPi)

            // Header "+" -> opens app directly into new Aspirational Idea composer
            val addIdeaIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_IDEA_COMPOSER, true)
            }
            val addIdeaPi = PendingIntent.getActivity(
                context,
                2002,
                addIdeaIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.aspirational_widget_btn_add, addIdeaPi)

            // Header refresh -> syncs from Google Sheets & reloads widget
            val refreshIntent = Intent(context, AspirationalWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                2003,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.aspirational_widget_btn_refresh, refreshPi)

            // List item click template -> opens clicked idea in app
            val templateIntent = Intent(context, AspirationalWidgetProvider::class.java).apply {
                action = ACTION_ITEM_CLICK
            }
            val templateFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val templatePi = PendingIntent.getBroadcast(context, 2004, templateIntent, templateFlags)
            views.setPendingIntentTemplate(R.id.aspirational_widget_list, templatePi)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun notifyDataChanged(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, AspirationalWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isNotEmpty()) {
                for (id in ids) {
                    updateWidget(context, manager, id)
                }
                @Suppress("DEPRECATION")
                manager.notifyAppWidgetViewDataChanged(ids, R.id.aspirational_widget_list)
            }
        }
    }
}
