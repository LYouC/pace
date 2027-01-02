package com.pace.app.shell.navigation

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.pace.app.feature.task.reminder.ReminderTask

internal enum class Destination { Scene, About, Diary, Ledger, Workspace }

// A restored task after process death starts fresh.
internal class LaunchState(enabled: Boolean) : ViewModel() {
    var destination by mutableStateOf(if (enabled) Destination.Scene else Destination.Workspace)
    var notificationTarget by mutableStateOf<String?>(null)

    fun openReminder(intent: Intent) {
        val id = intent.getStringExtra(ReminderTask) ?: return
        val uri = intent.data ?: return
        if (uri.scheme != "pace" || uri.authority != "reminder" ||
            uri.pathSegments.size != 3 || uri.pathSegments.first() != id) return
        notificationTarget = id
        destination = Destination.Workspace
    }
}
