package com.pace.app.feature.task.domain

import java.time.LocalDate
import java.time.LocalDateTime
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
    val checked: Map<String, LocalDateTime> = emptyMap(),
    val history: List<ReminderOccurrence> = emptyList(),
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
    private val now: () -> LocalDateTime = { today().atStartOfDay() },
) {
    private suspend fun update(change: (WorkspaceSnapshot) -> WorkspaceSnapshot) = storage.update { before ->
        val time = now().withSecond(0).withNano(0)
        change(ReminderPlan(before, time).settle()).markChecked(time)
    }

    suspend fun settleReminders() = update { it }

    fun <T> observe(time: Flow<java.time.ZonedDateTime>, present: (WorkspaceView, java.time.ZonedDateTime) -> T): Flow<T> =
        combine(storage.snapshot, time) { snapshot, reading -> present(WorkspaceView(snapshot, reading.toLocalDate(), now()), reading) }

    suspend fun read(date: LocalDate): WorkspaceView = WorkspaceView(storage.readSnapshot(), date, now())

    suspend fun editTask(edit: TaskEdit) = update { it.edit(edit, today(), now()) }
    suspend fun moveToToday(task: TaskReference, date: LocalDate, shiftReminders: Boolean = false) = update { current ->
        if (date != today()) throw InvalidTask(TaskError.DateChanged)
        val moved = TaskTree(current.tasks).moveToToday(task, date)
        if (!shiftReminders) current.copy(tasks = moved) else {
            val old = current.tasks.first { it.id == task.id }
            val time = now()
            val rules = old.reminders.shiftBy(reminderShift(old, date, null), time)
            current.copy(tasks = moved.map { if (it.id == task.id) it.withReminders(rules, time) else it })
        }
    }
    suspend fun deleteTasks(requests: List<TaskDeletionRequest>) = deleteTaskBranches(requests, today, ::update)
    suspend fun setTaskCompleted(task: TaskReference, done: Boolean, repeatDue: LocalDate? = null) =
        update { it.updateProgress(task, if (done) 4 else 0, repeatDue, today(), completion = true) }
    suspend fun setProgress(task: TaskReference, progress: Int, repeatDue: LocalDate? = null) =
        update { it.updateProgress(task, progress, repeatDue, today(), completion = false) }
    suspend fun changeToday(task: TaskReference, date: LocalDate, action: TodayAction) =
        update { it.changeToday(task, date, today(), action) }
    suspend fun changeRepeat(task: TaskReference, date: LocalDate, action: RepeatAction) =
        update { it.changeRepeat(task, date, today(), action) }
    suspend fun setTodaySkipped(tasks: List<TaskReference>, date: LocalDate, skipped: Boolean) =
        setTodaySkipped(tasks, date, skipped, today, ::update)
    suspend fun applyDetailAction(
        task: TaskReference, action: DetailAction, date: LocalDate, repeatDue: LocalDate?,
        expectedDescendants: List<TaskReference>? = null,
    ) = applyDetailAction(task, action, date, repeatDue, expectedDescendants, today, ::update)

    suspend fun confirm(
        expectedGuard: String,
        approved: List<ProposedTask>,
        change: (WorkspaceDraft, LocalDate) -> WorkspaceDraft,
    ) = update { before ->
        val date = today()
        if (workspaceFingerprint(before, approved.map { it.id }) != expectedGuard) throw InvalidTask(TaskError.Changed)
        val after = change(WorkspaceDraft(before, now()), date).result()
        if (describeWorkspaceChanges(before, after).toSet() != approved.toSet()) throw InvalidTask(TaskError.Changed)
        after
    }
}
