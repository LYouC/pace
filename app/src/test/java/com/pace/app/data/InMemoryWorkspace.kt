package com.pace.app.data

import com.pace.app.domain.InvalidTask
import com.pace.app.domain.TaskResult
import com.pace.app.domain.Workspace
import com.pace.app.domain.WorkspaceSnapshot
import com.pace.app.domain.WorkspaceStorage
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class InMemoryWorkspace(
    initialSnapshot: WorkspaceSnapshot = WorkspaceSnapshot(),
    private val today: () -> LocalDate = LocalDate::now,
) : WorkspaceStorage {
    private val state = MutableStateFlow(initialSnapshot)
    private val mutex = Mutex()
    override val snapshot = state.asStateFlow()
    override suspend fun readSnapshot() = state.value

    val operations = Workspace(this, today)

    override suspend fun update(operation: (WorkspaceSnapshot) -> WorkspaceSnapshot): TaskResult = mutex.withLock {
        try {
            state.value = operation(state.value)
            TaskResult.Saved
        } catch (failure: InvalidTask) {
            TaskResult.Failed(failure.error)
        }
    }
}
