package com.pace.app.feature.task.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pace.app.core.designsystem.controlShape
import com.pace.app.feature.task.domain.ReminderOccurrence
import com.pace.app.feature.task.domain.Task
import java.time.format.DateTimeFormatter

internal class ReminderSection(
    val today: Boolean, val upcoming: List<ReminderOccurrence>, val past: List<ReminderOccurrence>,
    val fold: Boolean, expandedState: MutableState<Boolean>, historyState: MutableState<Boolean>,
) {
    var expanded by expandedState
    var historyOpen by historyState
    val total = upcoming.size + past.size
    val itemCount get() = when {
        total == 0 -> 0
        !expanded -> 1
        !fold -> 1 + total
        else -> 2 + upcoming.size + if (historyOpen) past.size else 0
    }
}

@Composable
internal fun reminderSection(
    state: TodayUiState, today: Boolean, ids: Set<String>? = null,
    future: Boolean = true, history: Boolean = true,
): ReminderSection {
    val expanded = rememberSaveable(state.date) { mutableStateOf(false) }
    val historyOpen = rememberSaveable(state.date) { mutableStateOf(false) }
    return remember(state, ids, future, history) {
        fun eligible(item: ReminderOccurrence) = (!today || item.at.toLocalDate() == state.date) &&
            (ids == null || item.taskId in ids)
        val past = if (history) state.workspace.reminderHistory.filter(::eligible) else emptyList()
        ReminderSection(today, if (future) state.upcoming.filter(::eligible) else emptyList(), past,
            !today && future && past.isNotEmpty(), expanded, historyOpen)
    }
}

internal fun LazyListScope.reminderItems(section: ReminderSection, state: TodayUiState, open: (Task) -> Unit) {
    if (section.total == 0) return
    item(key = "reminders") {
        val angle by animateFloatAsState(if (section.expanded) 0f else -90f)
        TaskSectionHeading(if (section.today) "今日提醒" else "提醒", section.total,
            modifier = Modifier.heightIn(min = 48.dp).clip(controlShape)
                .clickable(role = Role.Button) { section.expanded = !section.expanded }
                .semantics { stateDescription = if (section.expanded) "已展开" else "已折叠" },
            trailing = {
                Spacer(Modifier.weight(1f))
                if (!section.expanded && section.today) section.upcoming.firstOrNull()?.let {
                    Text("下次 ${it.at.toLocalTime()}", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                }
                Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.padding(end = 12.dp)
                    .rotate(angle), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            })
        if (section.expanded && section.upcoming.isNotEmpty()) NotificationAccessHint()
    }
    if (!section.expanded) return
    fun rows(entries: List<ReminderOccurrence>, past: Boolean) {
        items(entries, key = { "reminder/${it.reminderId}/${it.at}" }) { item ->
            val task = state.plan.tree[item.taskId] ?: return@items
            val colors = MaterialTheme.colorScheme
            val muted = colors.onSurfaceVariant
            Row(Modifier.animateItem().fillMaxWidth().clip(controlShape).clickable(role = Role.Button) { open(task) }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column {
                    if (!section.today) Text(item.at.format(DateTimeFormatter.ofPattern(
                        if (item.at.year == state.date.year) "M月d日" else "yyyy/M/d")),
                        style = MaterialTheme.typography.labelSmall, color = muted)
                    Text(item.at.toLocalTime().toString(), style = MaterialTheme.typography.titleSmall,
                        color = if (past) muted else colors.primary)
                }
                Text(task.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = if (past) muted else colors.onSurface)
                if (past || task.repeatSchedule != null) Text(if (past) "已到点" else "重复",
                    style = MaterialTheme.typography.labelSmall, color = muted)
            }
        }
    }
    if (section.today) rows(section.past.asReversed(), true)
    rows(section.upcoming, false)
    if (section.fold) item(key = "reminder-history") {
        TextButton(onClick = { section.historyOpen = !section.historyOpen }) {
            Text(if (section.historyOpen) "收起历史" else "历史提醒 · ${section.past.size}")
        }
    }
    if (!section.today && (!section.fold || section.historyOpen)) rows(section.past, true)
}
