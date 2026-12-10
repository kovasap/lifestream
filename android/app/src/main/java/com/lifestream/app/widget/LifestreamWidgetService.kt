package com.lifestream.app.widget

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.content.ContextCompat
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

    companion object {
        /**
         * Returns the most recent [limit] observations strictly before [todayIso],
         * ordered chronologically (oldest -> newest) so they read naturally into Today.
         */
        fun selectRecentPastObservations(
            entries: List<Entry>,
            todayIso: String,
            limit: Int
        ): List<Entry> {
            val safeLimit = limit.coerceIn(0, 50)
            if (safeLimit == 0) return emptyList()
            val newestFirst = entries
                .filter { it.type == EntryType.OBSERVATION && it.date < todayIso }
                .sortedWith(
                    compareByDescending<Entry> { it.date }
                        .thenByDescending { it.order }
                        .thenByDescending { it.createdAt }
                        .thenByDescending { it.id }
                )
                .take(safeLimit)
            return newestFirst.reversed()
        }
    }
}

private sealed class WidgetRow {
    data class DayHeader(
        val dateIso: String,
        val label: String,
        val isToday: Boolean,
        val isOverdue: Boolean = false,
        val isPastObs: Boolean = false
    ) : WidgetRow()

    data class EntryItem(
        val entry: Entry,
        val displayDate: String,
        val completedOnDay: Boolean,
        val isOverdue: Boolean = false,
        val isPastObs: Boolean = false
    ) : WidgetRow()
}

private class ScheduleWidgetFactory(
    private val context: Context
) : RemoteViewsService.RemoteViewsFactory {

    private var rows: List<WidgetRow> = emptyList()
    private val headerFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())
    private val shortDateFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())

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
        val showPastObs = repo.widgetShowPastObservations
        val pastObsLimit = repo.getSettings().widgetPastObsCount

        val allEntries = repo.loadCachedEntries()
        val recentPastObs = if (showPastObs) {
            LifestreamWidgetService.selectRecentPastObservations(allEntries, todayIso, pastObsLimit)
        } else {
            emptyList()
        }
        val recurringEntries = allEntries.filter { it.isRecurring() }
        val nonRecurringUpcoming = allEntries.filter { e ->
            !e.isRecurring() &&
                e.date >= todayIso &&
                !(hideCompleted && e.type == EntryType.TASK && e.completed)
        }

        // Collect all uncompleted past tasks (non-recurring from any past date + recurring from last 14 days)
        val overdueItems = mutableListOf<WidgetRow.EntryItem>()
        for (e in allEntries) {
            if (!e.isRecurring() && e.type == EntryType.TASK && !e.completed && e.date < todayIso) {
                overdueItems.add(WidgetRow.EntryItem(e, e.date, completedOnDay = false, isOverdue = true))
            }
        }
        val recurringTasks = recurringEntries.filter { it.type == EntryType.TASK }
        if (recurringTasks.isNotEmpty()) {
            for (offset in 14L downTo 1L) {
                val pastIso = today.minusDays(offset).toString()
                for (entry in recurringTasks) {
                    if (Entry.recurrenceMatches(entry.date, entry.recurrence, pastIso) &&
                        !entry.isCompletedOnDate(pastIso)
                    ) {
                        overdueItems.add(WidgetRow.EntryItem(entry, pastIso, completedOnDay = false, isOverdue = true))
                    }
                }
            }
        }
        overdueItems.sortWith(
            compareBy<WidgetRow.EntryItem>(
                { it.displayDate },
                { it.entry.order },
                { it.entry.createdAt },
                { it.entry.id }
            )
        )

        val dayBuckets = sortedMapOf<String, MutableList<WidgetRow.EntryItem>>()

        for (e in nonRecurringUpcoming) {
            dayBuckets.getOrPut(e.date) { mutableListOf() }
                .add(WidgetRow.EntryItem(e, e.date, e.completed))
        }

        // Expand recurring tasks and recurring events across the next 14 days
        if (recurringEntries.isNotEmpty()) {
            val candidateDates = linkedSetOf<String>()
            for (offset in 0L..14L) {
                candidateDates.add(today.plusDays(offset).toString())
            }
            candidateDates.addAll(dayBuckets.keys)

            for (dateIso in candidateDates) {
                for (entry in recurringEntries) {
                    if (Entry.recurrenceMatches(entry.date, entry.recurrence, dateIso)) {
                        val done = entry.isCompletedOnDate(dateIso)
                        if (entry.type != EntryType.TASK || !hideCompleted || !done) {
                            dayBuckets.getOrPut(dateIso) { mutableListOf() }
                                .add(WidgetRow.EntryItem(entry, dateIso, done))
                        }
                    }
                }
            }
        }

        val built = ArrayList<WidgetRow>()
        if (recentPastObs.isNotEmpty()) {
            built.add(
                WidgetRow.DayHeader(
                    dateIso = "past_obs",
                    label = "Recent observations · ${recentPastObs.size}",
                    isToday = false,
                    isOverdue = false,
                    isPastObs = true
                )
            )
            for (obs in recentPastObs) {
                built.add(
                    WidgetRow.EntryItem(
                        entry = obs,
                        displayDate = obs.date,
                        completedOnDay = false,
                        isOverdue = false,
                        isPastObs = true
                    )
                )
            }
        }
        if (overdueItems.isNotEmpty()) {
            built.add(
                WidgetRow.DayHeader(
                    dateIso = "overdue",
                    label = "Overdue · ${overdueItems.size}",
                    isToday = false,
                    isOverdue = true
                )
            )
            built.addAll(overdueItems)
        }
        for ((dateIso, items) in dayBuckets) {
            val sortedItems = items.sortedWith(
                compareBy<WidgetRow.EntryItem>(
                    { it.entry.order },
                    { it.entry.type.sortRank },
                    { if (it.entry.type == EntryType.EVENT) it.entry.time.ifBlank { "99:99" } else "" },
                    { it.entry.createdAt },
                    { it.entry.id }
                )
            )
            val parsed = try { LocalDate.parse(dateIso) } catch (_: Exception) { null }
            val pretty = parsed?.format(headerFormatter) ?: dateIso
            val label = when (dateIso) {
                todayIso -> "Today · $pretty"
                tomorrowIso -> "Tomorrow · $pretty"
                else -> pretty
            }
            built.add(WidgetRow.DayHeader(dateIso, label, dateIso == todayIso))
            built.addAll(sortedItems)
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
                val colorRes = when {
                    row.isPastObs -> R.color.obs_color
                    row.isOverdue -> R.color.overdue_color
                    row.isToday -> R.color.event_color
                    else -> R.color.text_secondary
                }
                rv.setTextColor(R.id.widget_day_label, ContextCompat.getColor(context, colorRes))
                rv
            }

            is WidgetRow.EntryItem -> {
                val entry = row.entry
                val rv = RemoteViews(context.packageName, R.layout.widget_item_entry)

                val bgRes = when {
                    row.isOverdue -> R.drawable.widget_overdue_pill
                    entry.type == EntryType.EVENT -> R.drawable.widget_event_pill
                    entry.type == EntryType.TASK -> R.drawable.widget_task_pill
                    else -> R.drawable.widget_obs_pill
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
                            if (row.completedOnDay) R.drawable.ic_check_box_checked else R.drawable.ic_check_box_unchecked
                        )
                        val toggleFillIn = Intent().apply {
                            putExtra(LifestreamWidgetProvider.EXTRA_ITEM_ACTION, LifestreamWidgetProvider.ITEM_ACTION_TOGGLE_TASK)
                            putExtra(LifestreamWidgetProvider.EXTRA_ENTRY_ID, entry.id)
                            putExtra(LifestreamWidgetProvider.EXTRA_OCCURRENCE_DATE, row.displayDate)
                        }
                        rv.setOnClickFillInIntent(R.id.widget_entry_checkbox, toggleFillIn)
                    }

                    EntryType.OBSERVATION -> {
                        rv.setViewVisibility(R.id.widget_entry_checkbox, View.GONE)
                        rv.setViewVisibility(R.id.widget_entry_time, View.GONE)
                    }
                }

                val displayText = buildString {
                    append(entry.text.ifBlank { "(Empty)" })
                    if (entry.isRecurring()) append(" ↻")
                    if (row.isOverdue || row.isPastObs) {
                        val parsed = try { LocalDate.parse(row.displayDate) } catch (_: Exception) { null }
                        val shortDate = parsed?.format(shortDateFormatter) ?: row.displayDate
                        append(" · ")
                        append(shortDate)
                    }
                }
                rv.setTextViewText(R.id.widget_entry_text, displayText)

                val flags = if (entry.type == EntryType.TASK && row.completedOnDay) {
                    Paint.ANTI_ALIAS_FLAG or Paint.STRIKE_THRU_TEXT_FLAG
                } else {
                    Paint.ANTI_ALIAS_FLAG
                }
                rv.setInt(R.id.widget_entry_text, "setPaintFlags", flags)
                val textColorRes = if (entry.type == EntryType.TASK && row.completedOnDay) {
                    R.color.text_muted
                } else {
                    R.color.text_primary
                }
                rv.setTextColor(R.id.widget_entry_text, ContextCompat.getColor(context, textColorRes))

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
