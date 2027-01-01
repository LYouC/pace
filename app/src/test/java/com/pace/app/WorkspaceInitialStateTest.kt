package com.pace.app

import com.pace.app.data.InMemoryWorkspace
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceInitialStateTest {
    @Test
    fun workspaceStartsEmpty() {
        assertTrue(InMemoryWorkspace().snapshot.value.tasks.isEmpty())
    }
}
