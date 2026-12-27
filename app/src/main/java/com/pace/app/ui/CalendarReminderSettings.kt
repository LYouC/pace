package com.pace.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pace.app.PaceApplication
import com.pace.app.ReminderCalendar
import com.pace.app.calendarPermissions
import com.pace.app.hasCalendarAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CalendarReminderSettings(compact: Boolean = false) {
    val context = LocalContext.current
    val app = context.applicationContext as? PaceApplication ?: return
    val reminders = app.reminderNotifications
    val status by reminders.calendarStatus.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var calendars by remember { mutableStateOf<List<ReminderCalendar>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun load() {
        loading = true
        failed = false
        scope.launch {
            try {
                calendars = reminders.calendars()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                loading = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (context.hasCalendarAccess()) load() else denied = true
    }
    fun show() {
        open = true
        calendars = null
        failed = false
        denied = false
        if (context.hasCalendarAccess()) load()
    }
    fun choose(calendar: ReminderCalendar?) {
        open = false
        app.background.launch { reminders.selectCalendar(calendar) }
    }
    val error = status.error
    val target = status.calendar
    if (compact) {
        if (status.pending) {
            Text("正在更新日历…", style = MaterialTheme.typography.bodySmall)
        } else if (error != null || target == null) {
            TextButton(onClick = ::show) {
                Text(if (error != null) "日历未同步 · 查看" else "同时用日历提醒", style = MaterialTheme.typography.bodySmall)
            }
        }
    } else {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = ::show)
            .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("任务提醒", style = MaterialTheme.typography.bodyMedium)
                Text(if (status.pending) "正在更新日历…" else
                    error ?: target?.let { "已同步到日历 · ${it.name}" } ?: "由 pace 提醒 · 可同时用日历提醒",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
        }
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("任务提醒") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("关闭 pace 后，日历仍可独立提醒。请先确认日历能发通知。两个应用都开启通知时，可能收到两次提醒。")
                Text("将现有和新增提醒的任务标题、时间和重复规则写入所选日历，可能同步到云端或对共享成员可见。请在 pace 中修改提醒。",
                    style = MaterialTheme.typography.bodySmall)
                if (target != null) Text("切换或停用时，将移除 pace 写入的日程。", style = MaterialTheme.typography.bodySmall)
                if (error != null) Text("$error。当前由 pace 提醒，原日程可能仍在。", color = MaterialTheme.colorScheme.error)
                when {
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    denied -> TextButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                        open = false
                    }) { Text("前往设置允许日历读写") }
                    failed -> TextButton(onClick = ::load) { Text("读取日历失败，重试") }
                    calendars == null -> Button(onClick = { permission.launch(calendarPermissions) }) { Text("授权并选择日历") }
                    calendars.isNullOrEmpty() -> Text("没有可用的日历，请先在手机日历中启用可写日历。")
                    else -> calendars.orEmpty().forEach { calendar ->
                        Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { choose(calendar) }
                            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(target?.id == calendar.id && error == null, onClick = null)
                            Spacer(Modifier.width(10.dp))
                            Text(calendar.label)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } },
        dismissButton = {
            if (target != null || error != null) TextButton(onClick = { choose(null) }) { Text("停用日历提醒") }
        },
    )
}
