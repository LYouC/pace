package com.pace.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class InMemoryWorkspace(initialSnapshot: WorkspaceSnapshot = WorkspaceSnapshot()) :
    WorkspaceRepository {
    override val snapshot = MutableStateFlow(initialSnapshot).asStateFlow()
}
