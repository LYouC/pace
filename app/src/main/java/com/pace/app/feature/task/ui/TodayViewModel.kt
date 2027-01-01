package com.pace.app.feature.task.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pace.app.core.time.DeviceCalendar
import com.pace.app.feature.task.domain.DetailAction
import com.pace.app.feature.task.domain.RepeatAction
import com.pace.app.feature.task.domain.TaskDeletionRequest
import com.pace.app.feature.task.domain.TaskEdit
import com.pace.app.feature.task.domain.TaskError
import com.pace.app.feature.task.domain.TaskReference
import com.pace.app.feature.task.domain.TaskResult
import com.pace.app.feature.task.domain.TodayAction
import com.pace.app.feature.task.domain.Workspace
import com.pace.app.feature.task.domain.WorkspaceView
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class TodayUiState(
    val workspace: WorkspaceView,
    val zone: ZoneId,
) {
    val date get() = workspace.date
    val upcoming = workspace.reminders.upcoming()
    val tasks get() = workspace.tasks
    val loaded get() = workspace.loaded
    val loadFailed get() = workspace.loadFailed
    val repeating get() = workspace.repeating
    val repeatHistory get() = workspace.repeatHistory
    val plan get() = workspace.plan
    val orderedTasks = plan.tree.orderedTasks()
}

internal class TodayViewModel(
    private val workspace: Workspace,
    private val calendar: DeviceCalendar,
    private val afterSave: suspend () -> Unit = {},
) : ViewModel() {
    private val localDateAndZone = MutableStateFlow(calendar.now())
    val todayManagement = TaskManagement()
    val taskListManagement = TaskManagement()
    val taskListWrites = TaskListWrites(viewModelScope)
    val skipTodayActions = SkipTodayActions(viewModelScope, workspace::setTodaySkipped)

    val uiState = workspace.observe(localDateAndZone) { view, reading -> TodayUiState(view, reading.zone) }
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            localDateAndZone.value.let { TodayUiState(WorkspaceView.empty(it.toLocalDate()), it.zone) },
        )

    suspend fun editTask(edit: TaskEdit) = workspace.editTask(edit).also {
        if (it == TaskResult.Saved) afterSave()
    }
    suspend fun moveToToday(task: TaskReference, date: LocalDate, move: Boolean) = workspace.moveToToday(task, date, move)
    suspend fun setCompleted(task: TaskReference, done: Boolean, due: LocalDate?) =
        workspace.setTaskCompleted(task, done, due)
    fun deleteTasks(management: TaskManagement, requests: List<TaskDeletionRequest>) {
        if (!management.startDeletion(requests)) return
        viewModelScope.launch { management.finishDeletion(workspace.deleteTasks(requests)) }
    }
    suspend fun changeToday(task: TaskReference, date: LocalDate, action: TodayAction) =
        workspace.changeToday(task, date, action)
    suspend fun setProgress(task: TaskReference, progress: Int, due: LocalDate?) = workspace.setProgress(task, progress, due)
    suspend fun changeRepeat(task: TaskReference, date: LocalDate, action: RepeatAction) =
        workspace.changeRepeat(task, date, action)
    suspend fun applyDetailAction(
        task: TaskReference, action: DetailAction, date: LocalDate, repeatDue: LocalDate?, expectedDescendants: List<TaskReference>?,
    ) = workspace.applyDetailAction(task, action, date, repeatDue, expectedDescendants)

    fun refreshDate(): Long {
        val day = calendar.currentDay()
        if (day.date != localDateAndZone.value.toLocalDate()) todayManagement.clear()
        val current = calendar.now()
        localDateAndZone.value = current
        val next = uiState.value.upcoming.firstOrNull { it.at > current.toLocalDateTime() } ?: return day.millisUntilNextDay
        val wait = java.time.Duration.between(current, next.at.atZone(current.zone)).toMillis()
        return minOf(day.millisUntilNextDay, wait.coerceAtLeast(1))
    }
}

internal class TaskListFailure(val error: TaskError)

internal class TaskListWrites(private val scope: CoroutineScope) {
    private val failed = mutableStateListOf<TaskListFailure>()
    val failures: List<TaskListFailure> = failed

    fun submit(write: suspend () -> TaskResult) {
        scope.launch {
            val result = write()
            if (result is TaskResult.Failed) failed.add(TaskListFailure(result.error))
        }
    }

    fun acknowledge(receipt: TaskListFailure) {
        failed.remove(receipt)
    }
}
