package com.pace.app.data

import com.pace.app.domain.Task
import com.pace.app.domain.Arrangement
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.RepeatEvent
import com.pace.app.domain.RepeatStatus
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskDeletionRequest
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskReference
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TodayAction
import java.time.LocalDate
import kotlinx.coroutines.flow.StateFlow

internal data class WorkspaceSnapshot(
    val tasks: List<Task> = emptyList(),
    val loaded: Boolean = true,
    val loadFailed: Boolean = false,
    val arrangements: List<Arrangement> = emptyList(),
    val repeatEvents: List<RepeatEvent> = emptyList(),
    val ordinaryCompletedOn: Map<String, LocalDate> = emptyMap(),
)

internal enum class DetailAction { Complete, Restore, StopRepeat, ResumeRepeat, Delete }

internal data class SkipTodayResult(
    val applied: List<TaskReference> = emptyList(),
    val removedArrangements: Int = 0,
    val errors: List<TaskError> = emptyList(),
)

internal data class DeleteTasksResult(val removedIds: List<String> = emptyList(), val errors: List<TaskError> = emptyList())

internal sealed interface DetailActionResult {
    data class Applied(val task: Task, val repeat: RepeatStatus?) : DetailActionResult
    data class Deleted(val parentRevision: ParentRevision?) : DetailActionResult
    data class Failed(val error: TaskError) : DetailActionResult

    data class ParentRevision(val before: TaskReference, val after: TaskReference)
}

internal interface WorkspaceRepository {
    val snapshot: StateFlow<WorkspaceSnapshot>
    suspend fun readSnapshot(): WorkspaceSnapshot

    suspend fun editTask(edit: TaskEdit): TaskResult
    suspend fun setTaskCompleted(task: TaskReference, done: Boolean, repeatDue: LocalDate? = null): TaskResult
    suspend fun deleteTasks(requests: List<TaskDeletionRequest>): DeleteTasksResult
    suspend fun changeToday(task: TaskReference, date: LocalDate, action: TodayAction): TaskResult
    suspend fun setProgress(task: TaskReference, progress: Int, repeatDue: LocalDate? = null): TaskResult
    suspend fun changeRepeat(task: TaskReference, date: LocalDate, action: RepeatAction): TaskResult
    suspend fun setTodaySkipped(tasks: List<TaskReference>, date: LocalDate, skipped: Boolean): SkipTodayResult
    suspend fun applyDetailAction(
        task: TaskReference,
        action: DetailAction,
        date: LocalDate,
        repeatDue: LocalDate?,
        expectedDescendants: List<TaskReference>? = null,
    ): DetailActionResult
}
