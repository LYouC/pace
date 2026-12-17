package com.pace.app.ui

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
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.core.content.edit
import com.pace.app.notificationsAllowed

@Composable
internal fun rememberNotificationRequest(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return {
        val prefs = context.getSharedPreferences("workbench", Context.MODE_PRIVATE)
        if (!context.notificationsAllowed() && !prefs.getBoolean("askedForNotifications", false)) {
            prefs.edit { putBoolean("askedForNotifications", true) }
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
internal fun NotificationAccessHint() {
    val context = LocalContext.current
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
