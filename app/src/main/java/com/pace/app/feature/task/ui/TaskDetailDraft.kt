package com.pace.app.feature.task.ui

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pace.app.feature.task.domain.DetailAction
import com.pace.app.feature.task.domain.DetailActionResult
import com.pace.app.feature.task.domain.Importance
import com.pace.app.feature.task.domain.Reminder
import com.pace.app.feature.task.domain.RepeatFrequency
import com.pace.app.feature.task.domain.Task
import com.pace.app.feature.task.domain.TaskEdit
import com.pace.app.feature.task.domain.TaskResult
import com.pace.app.feature.task.domain.displayLabel
import java.math.BigDecimal
import java.time.DayOfWeek
import kotlinx.coroutines.launch

internal sealed interface TaskFormWriteState {
    data object Ready : TaskFormWriteState
    data object Saving : TaskFormWriteState
    data class Applying(val action: DetailAction) : TaskFormWriteState
    data class SaveFinished(val edit: TaskEdit, val result: TaskResult) : TaskFormWriteState
    data class ActionFinished(val result: DetailActionResult) : TaskFormWriteState
}

internal class TaskFormWriteViewModel : ViewModel() {
    var state by mutableStateOf<TaskFormWriteState>(TaskFormWriteState.Ready)
        private set

    fun save(edit: TaskEdit, commit: suspend (TaskEdit) -> TaskResult) {
        submit(TaskFormWriteState.Saving) { TaskFormWriteState.SaveFinished(edit, commit(edit)) }
    }

    fun apply(action: DetailAction, commit: suspend () -> DetailActionResult) {
        submit(TaskFormWriteState.Applying(action)) { TaskFormWriteState.ActionFinished(commit()) }
    }

    fun acknowledge(result: TaskFormWriteState) {
        if (state === result) state = TaskFormWriteState.Ready
    }

    private fun submit(pending: TaskFormWriteState, commit: suspend () -> TaskFormWriteState) {
        if (state != TaskFormWriteState.Ready) return
        state = pending
        viewModelScope.launch { state = commit() }
    }
}

internal data class TaskScheduleDraft(
    val frequency: RepeatFrequency? = null,
    val start: String? = null,
    val end: String? = null,
    val weekdays: Int = 0,
)

internal data class TaskDetailFields(
    val name: String = "",
    val description: String = "",
    val importance: Importance? = null,
    val schedule: TaskScheduleDraft = TaskScheduleDraft(),
    val showProgress: Boolean = false,
    val weight: Int? = null,
    val progress: Int = 0,
    val reminders: List<Reminder> = emptyList(),
)

internal fun Task?.detailFields(): TaskDetailFields {
    val rule = this?.repeatSchedule?.rule
    val schedule = when (rule?.frequency) {
        null -> TaskScheduleDraft(start = this?.expectedStart?.toString(), end = this?.expectedEnd?.toString())
        RepeatFrequency.Daily -> TaskScheduleDraft(rule.frequency)
        RepeatFrequency.Weekly -> TaskScheduleDraft(rule.frequency, weekdays = rule.weekdays.sumOf { 1 shl it.ordinal })
        RepeatFrequency.DateRange -> TaskScheduleDraft(rule.frequency, rule.start?.toString(), rule.end?.toString())
    }
    return TaskDetailFields(
        this?.title.orEmpty(), this?.description.orEmpty(), this?.importance, schedule,
        this?.showProgress ?: false, this?.weight, this?.progress ?: 0, this?.reminders.orEmpty(),
    )
}

internal val TaskDetailFieldsSaver = Saver<TaskDetailFields, Bundle>(
    save = { fields -> Bundle().apply {
        putString("name", fields.name)
        putString("description", fields.description)
        putString("importance", fields.importance?.name)
        putString("frequency", fields.schedule.frequency?.name)
        putString("start", fields.schedule.start)
        putString("end", fields.schedule.end)
        putInt("weekdays", fields.schedule.weekdays)
        putBoolean("showProgress", fields.showProgress)
        fields.weight?.let { putInt("weight", it) }
        putInt("progress", fields.progress)
        putSerializable("reminders", ArrayList(fields.reminders))
    } },
    restore = { bundle ->
        TaskDetailFields(
            bundle.getString("name").orEmpty(), bundle.getString("description").orEmpty(),
            bundle.getString("importance")?.let(Importance::valueOf),
            TaskScheduleDraft(bundle.getString("frequency")?.let(RepeatFrequency::valueOf), bundle.getString("start"),
                bundle.getString("end"), bundle.getInt("weekdays")),
            bundle.getBoolean("showProgress"), bundle.getInt("weight").takeIf { bundle.containsKey("weight") },
            bundle.getInt("progress"), bundle.getSerializable("reminders", ArrayList::class.java)?.filterIsInstance<Reminder>().orEmpty(),
        )
    },
)

internal data class TaskFieldConflict(val name: String, val saved: String, val draft: String)

internal data class TaskDetailMerge(
    val keepDraft: TaskDetailFields,
    val useSaved: TaskDetailFields,
    val conflicts: List<TaskFieldConflict>,
)

internal fun mergeTaskDetail(base: TaskDetailFields, draft: TaskDetailFields, saved: TaskDetailFields): TaskDetailMerge {
    val conflicts = mutableListOf<TaskFieldConflict>()
    fun fields(keepDraft: Boolean): TaskDetailFields {
        fun <T> pick(name: String, original: T, edited: T, latest: T, label: (T) -> String): T = when {
            edited == original -> latest
            latest == original || edited == latest -> edited
            else -> {
                if (keepDraft) conflicts += TaskFieldConflict(name, label(latest), label(edited))
                if (keepDraft) edited else latest
            }
        }
        val typeConflict = (draft.schedule.frequency == null) != (saved.schedule.frequency == null) &&
            (draft.reminders != saved.reminders)
        val pair = if (typeConflict) {
            pick("日期、重复规则和提醒", base.schedule to base.reminders,
                draft.schedule to draft.reminders, saved.schedule to saved.reminders) { (schedule, reminders) ->
                schedule.label() + " · " + reminders.joinToString("、") { it.label() }.ifEmpty { "无提醒" }
            }
        } else null
        return TaskDetailFields(
            pick("名称", base.name, draft.name, saved.name) { it },
            pick("说明", base.description, draft.description, saved.description) { it },
            pick("重要性", base.importance, draft.importance, saved.importance) { it.displayLabel() },
            pair?.first ?: pick("日期和重复规则", base.schedule, draft.schedule, saved.schedule, TaskScheduleDraft::label),
            pick("显示进度", base.showProgress, draft.showProgress, saved.showProgress) { if (it) "开启" else "关闭" },
            pick("步骤权重", base.weight, draft.weight, saved.weight) { it?.let { value -> BigDecimal.valueOf(value.toLong(), 2).toPlainString() } ?: "平均分配" },
            pick("进度", base.progress, draft.progress, saved.progress) { progressLabels[it] },
            pair?.second ?: pick("提醒", base.reminders, draft.reminders, saved.reminders) { rules ->
                rules.joinToString("、") { it.label() }.ifEmpty { "无" }
            },
        )
    }
    return TaskDetailMerge(fields(keepDraft = true), fields(keepDraft = false), conflicts)
}

private fun TaskScheduleDraft.label(): String = when (frequency) {
    null -> "预计开始 ${start ?: "未设置"}，预计完成 ${end ?: "未设置"}"
    RepeatFrequency.Daily -> "每天"
    RepeatFrequency.Weekly -> DayOfWeek.entries.filter { weekdays and (1 shl it.ordinal) != 0 }
        .joinToString("、") { "周${"一二三四五六日"[it.ordinal]}" }.ifEmpty { "每周，未选星期" }
    RepeatFrequency.DateRange -> "每天 ${start ?: "未设置开始"} 至 ${end ?: "未设置结束"}"
}
