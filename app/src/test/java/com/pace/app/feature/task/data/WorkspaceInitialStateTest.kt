package com.pace.app.feature.task.data

import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceInitialStateTest {
    @Test
    fun workspaceStartsEmpty() {
        assertTrue(InMemoryWorkspace().snapshot.value.tasks.isEmpty())
    }
}
