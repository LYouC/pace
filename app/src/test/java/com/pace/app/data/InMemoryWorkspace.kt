package com.pace.app.data

import com.pace.app.domain.InvalidTask
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskDeletionRequest
import com.pace.app.domain.TaskReference
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TodayAction
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class InMemoryWorkspace(
    initialSnapshot: WorkspaceSnapshot = WorkspaceSnapshot(),
    private val today: () -> LocalDate = LocalDate::now,
) : WorkspaceRepository {
    private val state = MutableStateFlow(initialSnapshot)
    private val mutex = Mutex()
    override val snapshot = state.asStateFlow()
    override suspend fun readSnapshot() = state.value

    override suspend fun editTask(edit: TaskEdit) = update { it.edit(edit, today()) }
    override suspend fun deleteTasks(requests: List<TaskDeletionRequest>) = deleteTaskBranches(requests, today, ::update)
    override suspend fun setTaskCompleted(task: TaskReference, done: Boolean, repeatDue: LocalDate?) =
        update { it.updateProgress(task, if (done) 4 else 0, repeatDue, today(), completion = true) }
    override suspend fun setProgress(task: TaskReference, progress: Int, repeatDue: LocalDate?) =
        update { it.updateProgress(task, progress, repeatDue, today(), completion = false) }
    override suspend fun changeToday(task: TaskReference, date: LocalDate, action: TodayAction) =
        update { it.changeToday(task, date, today(), action) }
    override suspend fun changeRepeat(task: TaskReference, date: LocalDate, action: RepeatAction) =
        update { it.changeRepeat(task, date, today(), action) }
    override suspend fun setTodaySkipped(tasks: List<TaskReference>, date: LocalDate, skipped: Boolean) =
        setTodaySkipped(tasks, date, skipped, today, ::update)
    override suspend fun applyDetailAction(
        task: TaskReference, action: DetailAction, date: LocalDate, repeatDue: LocalDate?, expectedDescendants: List<TaskReference>?,
    ) = applyDetailAction(task, action, date, repeatDue, expectedDescendants, today, ::update)

    private suspend fun update(operation: (WorkspaceSnapshot) -> WorkspaceSnapshot): TaskResult = mutex.withLock {
        try {
            state.value = operation(state.value)
            TaskResult.Saved
        } catch (failure: InvalidTask) {
            TaskResult.Failed(failure.error)
        }
    }
}
