package com.pace.app.data

import kotlinx.coroutines.flow.StateFlow

internal data class WorkspaceSnapshot(val taskTitles: List<String> = emptyList())

internal interface WorkspaceRepository {
    val snapshot: StateFlow<WorkspaceSnapshot>
}
