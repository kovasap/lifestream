package com.lifestream.app.ui

import android.app.TimePickerDialog
import android.content.Context
import android.view.LayoutInflater
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lifestream.app.R
import com.lifestream.app.data.AppSettings
import com.lifestream.app.data.LifestreamRepository
import java.util.Locale

object SettingsDialog {

    private val leadMinuteOptions = listOf(5, 10, 15, 30, 60)

    fun show(
        context: Context,
        repo: LifestreamRepository,
        onTestAllNotifications: (leadMinutes: Int) -> Unit,
        onSyncNow: () -> Unit
    ) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_settings, null)
        val current = repo.getSettings()
        var chosenHour = current.taskNotifyHour
        var chosenMinute = current.taskNotifyMinute

        val leadSpinner = view.findViewById<Spinner>(R.id.spinner_event_lead)
        val leadLabels = leadMinuteOptions.map { "$it minutes before" }
        leadSpinner.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, leadLabels)
        val initialIdx = leadMinuteOptions.indexOf(current.eventLeadMinutes).takeIf { it >= 0 } ?: 2
        leadSpinner.setSelection(initialIdx)

        val taskTimeText = view.findViewById<TextView>(R.id.text_task_notify_time)
        val changeTimeBtn = view.findViewById<Button>(R.id.btn_change_task_time)
        val obsCountInput = view.findViewById<EditText>(R.id.edit_widget_obs_count)
        val testAllBtn = view.findViewById<Button>(R.id.btn_test_all_notifs)
        val syncNowBtn = view.findViewById<Button>(R.id.btn_sync_now)

        obsCountInput.setText(current.widgetPastObsCount.toString())

        fun updateTimeLabel() {
            val period = if (chosenHour < 12) "AM" else "PM"
            val h12 = when {
                chosenHour == 0 -> 12
                chosenHour > 12 -> chosenHour - 12
                else -> chosenHour
            }
            taskTimeText.text = String.format(Locale.getDefault(), "%d:%02d %s", h12, chosenMinute, period)
        }
        updateTimeLabel()

        changeTimeBtn.setOnClickListener {
            TimePickerDialog(
                context,
                { _, hourOfDay, minute ->
                    chosenHour = hourOfDay
                    chosenMinute = minute
                    updateTimeLabel()
                },
                chosenHour,
                chosenMinute,
                false
            ).show()
        }

        testAllBtn.setOnClickListener {
            val lead = leadMinuteOptions[leadSpinner.selectedItemPosition]
            onTestAllNotifications(lead)
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.settings_title)
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ ->
                val selectedLead = leadMinuteOptions[leadSpinner.selectedItemPosition]
                val obsCount = obsCountInput.text?.toString()?.trim()?.toIntOrNull()?.coerceIn(1, 50)
                    ?: current.widgetPastObsCount
                repo.saveSettings(
                    AppSettings(
                        eventLeadMinutes = selectedLead,
                        taskNotifyHour = chosenHour,
                        taskNotifyMinute = chosenMinute,
                        widgetPastObsCount = obsCount
                    )
                )
                Toast.makeText(context, "Settings saved", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .create()

        syncNowBtn.setOnClickListener {
            dialog.dismiss()
            onSyncNow()
        }

        dialog.show()
    }
}
