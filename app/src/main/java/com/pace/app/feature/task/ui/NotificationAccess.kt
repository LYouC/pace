package com.pace.app.feature.task.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pace.app.feature.task.reminder.ReminderNotifications
import com.pace.app.feature.task.reminder.notificationsAllowed

internal val LocalTaskReminders = staticCompositionLocalOf<ReminderNotifications?> { null }

@Composable
internal fun rememberNotificationRequest(): () -> Unit {
    val context = LocalContext.current
    val reminders = LocalTaskReminders.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return {
        val prefs = context.getSharedPreferences("workbench", Context.MODE_PRIVATE)
        val status = reminders?.calendarStatus?.value
        if ((status?.calendar == null || status.error != null) &&
            !context.notificationsAllowed() && !prefs.getBoolean("askedForNotifications", false)) {
            prefs.edit { putBoolean("askedForNotifications", true) }
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
internal fun NotificationAccessHint() {
    val context = LocalContext.current
    val reminders = LocalTaskReminders.current ?: return
    val status by reminders.calendarStatus.collectAsStateWithLifecycle()
    CalendarReminderSettings(compact = true)
    if (status.calendar != null && status.error == null) return
    var allowed by remember { mutableStateOf(context.notificationsAllowed()) }
    LifecycleResumeEffect(context) {
        allowed = context.notificationsAllowed()
        onPauseOrDispose {}
    }
    if (!allowed) TextButton(onClick = {
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }) {
        Text("通知未开启 · 前往设置", style = MaterialTheme.typography.bodySmall)
    }
}
