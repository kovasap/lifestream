package com.lifestream.app.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lifestream.app.R
import com.lifestream.app.data.LifestreamRepository
import com.lifestream.app.notifications.NotificationPlanner
import com.lifestream.app.notifications.NotificationReceiver
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Lightweight translucent dialog activity launched directly from the "Reschedule" action
 * on a task notification. Lets the user move the task to Tomorrow, +2 days, +3 days, or
 * Next Saturday with a single tap without opening the full app.
 */
class RescheduleTaskActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val entryId = intent.getStringExtra(EXTRA_ENTRY_ID)
        val entryText = intent.getStringExtra(EXTRA_ENTRY_TEXT)?.takeIf { it.isNotBlank() } ?: "Task"
        val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)

        if (entryId.isNullOrBlank()) {
            finish()
            return
        }

        val options = NotificationPlanner.rescheduleOptions(LocalDate.now())
        val dateFmt = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())
        val labels = options.map { opt ->
            "${opt.label} (${opt.targetDate.format(dateFmt)})"
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle("Reschedule \"$entryText\"")
            .setItems(labels) { _, which ->
                val chosen = options[which]
                val repo = LifestreamRepository(applicationContext)
                repo.rescheduleEntry(entryId, chosen.targetDate.toString())
                if (notifId != -1) {
                    NotificationReceiver.cancelTaskNotification(this, notifId)
                }
                Toast.makeText(
                    this,
                    "Rescheduled to ${chosen.targetDate.format(dateFmt)}",
                    Toast.LENGTH_SHORT
                ).show()
                finish()
            }
            .setNegativeButton(R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    companion object {
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_ENTRY_TEXT = "entry_text"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }
}
