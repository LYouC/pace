package com.pace.app.domain

import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

internal data class Completion(val date: LocalDate, val order: Long)

internal data class WorkspaceSnapshot(
    val tasks: List<Task> = emptyList(),
    val loaded: Boolean = true,
    val loadFailed: Boolean = false,
    val arrangements: List<Arrangement> = emptyList(),
    val repeatEvents: List<RepeatEvent> = emptyList(),
    val ordinaryCompletions: Map<String, Completion> = emptyMap(),
) {
    // Use write order across both kinds of task, independent of wall-clock changes.
    fun nextCompletion(date: LocalDate): Completion {
        val ordinary = ordinaryCompletions.values.maxOfOrNull(Completion::order) ?: 0L
        val repeated = repeatEvents.maxOfOrNull { it.completion?.order ?: 0L } ?: 0L
        return Completion(date, maxOf(ordinary, repeated) + 1)
    }
}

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

internal interface WorkspaceStorage {
    val snapshot: StateFlow<WorkspaceSnapshot>
    suspend fun readSnapshot(): WorkspaceSnapshot

    // The transformation runs against the latest state inside the write transaction.
    suspend fun update(operation: (WorkspaceSnapshot) -> WorkspaceSnapshot): TaskResult
}

internal class Workspace(
    private val storage: WorkspaceStorage,
    private val today: () -> LocalDate,
) {
    fun <T> observe(time: Flow<Pair<LocalDate, java.time.ZoneId>>, present: (WorkspaceView, Pair<LocalDate, java.time.ZoneId>) -> T): Flow<T> =
        combine(storage.snapshot, time) { snapshot, reading -> present(WorkspaceView(snapshot, reading.first), reading) }

    suspend fun read(date: LocalDate): WorkspaceView = WorkspaceView(storage.readSnapshot(), date)

    suspend fun editTask(edit: TaskEdit) = storage.update { it.edit(edit, today()) }
    suspend fun moveToToday(task: TaskReference, date: LocalDate) = storage.update { current ->
        if (date != today()) throw InvalidTask(TaskError.DateChanged)
        current.copy(tasks = TaskTree(current.tasks).moveToToday(task, date))
    }
    suspend fun deleteTasks(requests: List<TaskDeletionRequest>) = deleteTaskBranches(requests, today, storage::update)
    suspend fun setTaskCompleted(task: TaskReference, done: Boolean, repeatDue: LocalDate? = null) =
        storage.update { it.updateProgress(task, if (done) 4 else 0, repeatDue, today(), completion = true) }
    suspend fun setProgress(task: TaskReference, progress: Int, repeatDue: LocalDate? = null) =
        storage.update { it.updateProgress(task, progress, repeatDue, today(), completion = false) }
    suspend fun changeToday(task: TaskReference, date: LocalDate, action: TodayAction) =
        storage.update { it.changeToday(task, date, today(), action) }
    suspend fun changeRepeat(task: TaskReference, date: LocalDate, action: RepeatAction) =
        storage.update { it.changeRepeat(task, date, today(), action) }
    suspend fun setTodaySkipped(tasks: List<TaskReference>, date: LocalDate, skipped: Boolean) =
        setTodaySkipped(tasks, date, skipped, today, storage::update)
    suspend fun applyDetailAction(
        task: TaskReference, action: DetailAction, date: LocalDate, repeatDue: LocalDate?,
        expectedDescendants: List<TaskReference>? = null,
    ) = applyDetailAction(task, action, date, repeatDue, expectedDescendants, today, storage::update)

    suspend fun confirm(
        expectedGuard: String,
        approved: List<ProposedTask>,
        change: (WorkspaceDraft, LocalDate) -> WorkspaceDraft,
    ) = storage.update { before ->
        val date = today()
        if (workspaceFingerprint(before, approved.map { it.id }) != expectedGuard) throw InvalidTask(TaskError.Changed)
        val after = change(WorkspaceDraft(before), date).result()
        if (describeWorkspaceChanges(before, after).toSet() != approved.toSet()) throw InvalidTask(TaskError.Changed)
        after
    }
}
