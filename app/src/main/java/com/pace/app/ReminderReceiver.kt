package com.pace.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pace.app.feature.task.domain.ReminderOccurrence
import java.time.LocalDateTime
import kotlinx.coroutines.launch

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val parts = intent.data?.pathSegments?.takeIf { it.size == 3 } ?: return
        val item = ReminderOccurrence(parts[0], parts[1], LocalDateTime.parse(parts[2]))
        val result = goAsync()
        val app = context.applicationContext as PaceApplication
        app.background.launch {
            try {
                app.reminderNotifications.sync(item)
            } finally {
                result.finish()
            }
        }
    }
}
