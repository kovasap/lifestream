package com.lifestream.app.widget

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.lifestream.app.R
import com.lifestream.app.data.Entry
import com.lifestream.app.data.EntryType
import com.lifestream.app.data.LifestreamRepository
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class LifestreamWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return ScheduleWidgetFactory(applicationContext)
    }
}

private sealed class WidgetRow {
    data class DayHeader(val dateIso: String, val label: String, val isToday: Boolean) : WidgetRow()
    data class EntryItem(val entry: Entry) : WidgetRow()
}

private class ScheduleWidgetFactory(
    private val context: Context
) : RemoteViewsService.RemoteViewsFactory {

    private var rows: List<WidgetRow> = emptyList()
    private val headerFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())

    override fun onCreate() {
        loadRows()
    }

    override fun onDataSetChanged() {
        loadRows()
    }

    private fun loadRows() {
        val repo = LifestreamRepository(context)
        val today = LocalDate.now()
        val todayIso = today.toString()
        val tomorrowIso = today.plusDays(1).toString()
        val hideCompleted = repo.hideCompleted

        val entries = repo.loadCachedEntries()
            .filter { entry ->
                entry.date >= todayIso &&
                    !(hideCompleted && entry.type == EntryType.TASK && entry.completed)
            }

        val grouped = entries.groupBy { it.date }.toSortedMap()
        val built = ArrayList<WidgetRow>()

        for ((dateIso, dayEntries) in grouped) {
            val parsed = try {
                LocalDate.parse(dateIso)
            } catch (_: Exception) {
                null
            }
            val pretty = parsed?.format(headerFormatter) ?: dateIso
            val label = when (dateIso) {
                todayIso -> "Today · $pretty"
                tomorrowIso -> "Tomorrow · $pretty"
                else -> pretty
            }
            built.add(WidgetRow.DayHeader(dateIso, label, dateIso == todayIso))
            for (e in dayEntries) {
                built.add(WidgetRow.EntryItem(e))
            }
        }
        rows = built
    }

    override fun onDestroy() {
        rows = emptyList()
    }

    override fun getCount(): Int = rows.size

    override fun getViewAt(position: Int): RemoteViews {
        if (position < 0 || position >= rows.size) {
            return RemoteViews(context.packageName, R.layout.widget_item_day_header)
        }
        return when (val row = rows[position]) {
            is WidgetRow.DayHeader -> {
                val rv = RemoteViews(context.packageName, R.layout.widget_item_day_header)
                rv.setTextViewText(R.id.widget_day_label, row.label)
                rv.setTextColor(
                    R.id.widget_day_label,
                    if (row.isToday) Color.parseColor("#2563EB") else Color.parseColor("#57534E")
                )
                rv
            }

            is WidgetRow.EntryItem -> {
                val entry = row.entry
                val rv = RemoteViews(context.packageName, R.layout.widget_item_entry)

                val bgRes = when (entry.type) {
                    EntryType.EVENT -> R.drawable.widget_event_pill
                    EntryType.TASK -> R.drawable.widget_task_pill
                    EntryType.OBSERVATION -> R.drawable.widget_obs_pill
                }
                rv.setInt(R.id.widget_entry_root, "setBackgroundResource", bgRes)

                when (entry.type) {
                    EntryType.EVENT -> {
                        rv.setViewVisibility(R.id.widget_entry_checkbox, View.GONE)
                        rv.setViewVisibility(R.id.widget_entry_time, View.VISIBLE)
                        rv.setTextViewText(
                            R.id.widget_entry_time,
                            entry.formattedTime12h().ifBlank { "All day" }
                        )
                    }

                    EntryType.TASK -> {
                        rv.setViewVisibility(R.id.widget_entry_time, View.GONE)
                        rv.setViewVisibility(R.id.widget_entry_checkbox, View.VISIBLE)
                        rv.setImageViewResource(
                            R.id.widget_entry_checkbox,
                            if (entry.completed) R.drawable.ic_check_box_checked else R.drawable.ic_check_box_unchecked
                        )
                        val toggleFillIn = Intent().apply {
                            putExtra(LifestreamWidgetProvider.EXTRA_ITEM_ACTION, LifestreamWidgetProvider.ITEM_ACTION_TOGGLE_TASK)
                            putExtra(LifestreamWidgetProvider.EXTRA_ENTRY_ID, entry.id)
                        }
                        rv.setOnClickFillInIntent(R.id.widget_entry_checkbox, toggleFillIn)
                    }

                    EntryType.OBSERVATION -> {
                        rv.setViewVisibility(R.id.widget_entry_checkbox, View.GONE)
                        rv.setViewVisibility(R.id.widget_entry_time, View.GONE)
                    }
                }

                rv.setTextViewText(R.id.widget_entry_text, entry.text.ifBlank { "(Empty)" })
                val flags = if (entry.type == EntryType.TASK && entry.completed) {
                    Paint.ANTI_ALIAS_FLAG or Paint.STRIKE_THRU_TEXT_FLAG
                } else {
                    Paint.ANTI_ALIAS_FLAG
                }
                rv.setInt(R.id.widget_entry_text, "setPaintFlags", flags)
                rv.setTextColor(
                    R.id.widget_entry_text,
                    if (entry.type == EntryType.TASK && entry.completed) {
                        Color.parseColor("#8C857E")
                    } else {
                        Color.parseColor("#1C1917")
                    }
                )

                val openFillIn = Intent().apply {
                    putExtra(LifestreamWidgetProvider.EXTRA_ITEM_ACTION, LifestreamWidgetProvider.ITEM_ACTION_OPEN_ENTRY)
                    putExtra(LifestreamWidgetProvider.EXTRA_ENTRY_ID, entry.id)
                }
                rv.setOnClickFillInIntent(R.id.widget_entry_text, openFillIn)
                rv.setOnClickFillInIntent(R.id.widget_entry_root, openFillIn)
                rv
            }
        }
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 2
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
}
