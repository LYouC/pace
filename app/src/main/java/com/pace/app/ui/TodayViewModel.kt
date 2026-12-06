package com.pace.app.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pace.app.data.DetailAction
import com.pace.app.data.WorkspaceRepository
import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.domain.Arrangement
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.RepeatEvent
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.RepeatStatus
import com.pace.app.domain.Task
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskDeletionRequest
import com.pace.app.domain.TaskReference
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TodayAction
import com.pace.app.domain.TodayPlan
import com.pace.app.domain.WorkspaceCalendar
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class TodayUiState(
    val date: LocalDate,
    val zone: ZoneId,
    val tasks: List<Task>,
    val loaded: Boolean = true,
    val loadFailed: Boolean = false,
    val arrangements: List<Arrangement> = emptyList(),
    val repeating: Map<String, RepeatStatus> = emptyMap(),
    val repeatHistory: Map<String, List<RepeatEvent>> = emptyMap(),
) {
    val plan = TodayPlan(tasks, arrangements, date, repeating)
    val orderedTasks = plan.tree.orderedTasks()
}

internal class TodayViewModel(
    private val workspace: WorkspaceRepository,
    private val calendar: WorkspaceCalendar,
) : ViewModel() {
    private val localDateAndZone = MutableStateFlow(calendar.now().let { it.toLocalDate() to it.zone })
    val todayManagement = TaskManagement()
    val taskListManagement = TaskManagement()
    val taskListWrites = TaskListWrites(viewModelScope)
    val skipTodayActions = SkipTodayActions(viewModelScope, workspace::setTodaySkipped)

    private fun project(snapshot: WorkspaceSnapshot, date: LocalDate, zone: ZoneId): TodayUiState {
        val repeats = RepeatPlan(snapshot.tasks, snapshot.repeatEvents, snapshot.arrangements, date)
        val statuses = snapshot.tasks.mapNotNull { task -> repeats.status(task)?.let { task.id to it } }.toMap()
        val tasks = snapshot.tasks.map { task -> statuses[task.id]?.let { task.copy(progress = it.progress) } ?: task }
        val history = snapshot.repeatEvents.filter { it.completedOn != null }.groupBy(RepeatEvent::taskId)
        return TodayUiState(
            date, zone, tasks, snapshot.loaded, snapshot.loadFailed, repeats.displayedArrangements(), statuses, history,
        )
    }

    val uiState = combine(workspace.snapshot, localDateAndZone) { snapshot, (date, zone) ->
        project(snapshot, date, zone)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            localDateAndZone.value.let { (date, zone) -> TodayUiState(date, zone, emptyList(), loaded = false) },
        )

    suspend fun editTask(edit: TaskEdit) = workspace.editTask(edit)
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
        if (day.date != localDateAndZone.value.first) todayManagement.clear()
        localDateAndZone.value = day.date to day.zone
        return day.millisUntilNextDay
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
