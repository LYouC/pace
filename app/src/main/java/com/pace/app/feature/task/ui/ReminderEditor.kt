package com.pace.app.feature.task.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.pace.app.core.designsystem.DetailIcon
import com.pace.app.core.designsystem.DetailLine
import com.pace.app.feature.task.domain.Reminder
import com.pace.app.feature.task.domain.RepeatRule
import com.pace.app.feature.task.domain.hasTimeConflict
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

@Composable
internal fun ReminderEditor(
    rules: List<Reminder>, original: List<Reminder>, now: LocalDateTime,
    repeating: Boolean, schedule: RepeatRule?, initial: LocalDate?,
    onChange: (List<Reminder>) -> Unit,
) {
    val context = LocalContext.current
    var scope by remember { mutableStateOf<Pair<Reminder, Boolean>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    fun chooseDay(day: LocalDate, onPick: (LocalDate) -> Unit) {
        DatePickerDialog(context, { _, year, month, date ->
            onPick(LocalDate.of(year, month + 1, date))
        }, day.year, day.monthValue - 1, day.dayOfMonth).show()
    }
    fun replace(old: Reminder?, new: Reminder?) {
        val changed = rules.filterNot { it.id == old?.id } + listOfNotNull(new)
        if (changed.hasTimeConflict(now)) {
            error = "这个时间已经有提醒了"
            return
        }
        error = null
        onChange(changed)
    }
    fun pickTime(old: Reminder?, day: LocalDate?, single: Boolean = false) {
        val time = (if (single) old?.timeOn(requireNotNull(day)) else old?.time)
            ?: old?.time ?: now.plusHours(1).toLocalTime()
        TimePickerDialog(context, { _, hour, minute ->
            val selected = LocalTime.of(hour, minute)
            if (day != null && day.atTime(selected) <= now) {
                error = "请选择未来的提醒时间"
            } else {
                val new = when {
                    old == null -> Reminder(UUID.randomUUID().toString(), day, selected)
                    single -> old.onDay(requireNotNull(day), selected)
                    else -> old.copy(date = day, time = selected)
                }
                replace(old, new)
            }
        }, time.hour, time.minute, true).show()
    }
    fun edit(old: Reminder?, remove: Boolean = false) {
        error = null
        when {
            repeating && old != null -> scope = old to remove
            remove -> replace(old, null)
            repeating -> pickTime(null, null)
            else -> chooseDay(old?.date ?: maxOf(initial ?: now.toLocalDate(), now.toLocalDate())) { pickTime(old, it) }
        }
    }

    HorizontalDivider(Modifier.padding(start = 28.dp))
    DetailLine(Modifier.clickable(role = Role.Button) { edit(null) }, icon = { DetailIcon(Icons.Outlined.Notifications) }) {
        Text("提醒", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text("添加提醒", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    val visible = rules.filter { it.date == null || it.futureOnce(now) || it !in original }
        .sortedWith(compareBy(Reminder::date, Reminder::time))
    for (rule in visible) {
        val label = rule.copy(overrides = rule.overrides.filterKeys { it >= now.toLocalDate() }).label()
        DetailLine(Modifier.padding(start = 28.dp)) {
            Text(label, Modifier.weight(1f).clickable(role = Role.Button) { edit(rule) }.padding(vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium)
            IconButton(onClick = { edit(rule, true) }) {
                Icon(Icons.Outlined.Close, "取消提醒 $label", Modifier.size(18.dp))
            }
        }
    }
    if (visible.isNotEmpty()) NotificationAccessHint()
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

    scope?.let { (old, remove) ->
        val today = now.toLocalDate()
        val next = schedule?.next(if (today.atTime(old.timeOn(today) ?: old.time) > now) today else today.plusDays(1))
        AlertDialog(
            onDismissRequest = { scope = null },
            title = { Text(if (remove) "取消提醒" else "修改提醒") },
            text = {
                Column {
                    TextButton(enabled = next != null, onClick = {
                        scope = null
                        chooseDay(requireNotNull(next)) { day ->
                            when {
                                !schedule.matches(day) || day < today -> error = "请选择有效的应做日"
                                remove -> replace(old, old.onDay(day, null))
                                else -> pickTime(old, day, true)
                            }
                        }
                    }) { Text("仅本次 · 选择应做日") }
                    TextButton(onClick = {
                        scope = null
                        if (remove) replace(old, null) else pickTime(old, null)
                    }) { Text("所有后续") }
                }
            },
            confirmButton = { TextButton(onClick = { scope = null }) { Text("返回") } },
        )
    }
}

@Composable
internal fun ShiftReminderDialog(
    shifted: List<Reminder>, now: LocalDateTime, onDismiss: () -> Unit, onChoose: (Boolean) -> Unit,
) {
    val valid = shifted.all { it.futureOnce(now) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("同步移动提醒？") },
        text = { Text(shifted.joinToString("\n") { it.label() } + if (valid) "" else "\n移动后有提醒已过期，请保留原时间或手动修改。") },
        confirmButton = { TextButton(enabled = valid, onClick = { onChoose(true) }) { Text("同步移动") } },
        dismissButton = { TextButton(onClick = { onChoose(false) }) { Text("保留原时间") } },
    )
}
