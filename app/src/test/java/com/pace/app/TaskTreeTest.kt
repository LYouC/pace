package com.pace.app

import com.pace.app.data.InMemoryWorkspace
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TaskTree
import com.pace.app.ui.parseStepWeight
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskTreeTest {
    @Test
    fun stepWeightInputConvertsExactHundredths() {
        assertEquals(15, parseStepWeight("0.15"))
        assertEquals(20, parseStepWeight(" 0,2 "))
        assertEquals(99, parseStepWeight(".99"))
        for (input in listOf("", "0", "0.00", "1.00", "15", "0.150", "0.151", "1e-2", "-0.01")) {
            assertNull(input, parseStepWeight(input))
        }
    }

    @Test
    fun invalidStepLeavesWholeEditUnchanged() = runBlocking {
        val workspace = InMemoryWorkspace()
        assertEquals(TaskResult.Saved, workspace.editTask(newTask("报告", listOf("核对数据"))))
        val original = workspace.snapshot.value
        val root = original.tasks.first()
        val result = workspace.editTask(
            newTask("周报", listOf("整理表格", "字".repeat(201))).copy(task = root.reference),
        )

        assertEquals(TaskResult.Failed(TaskError.TitleTooLong), result)
        assertEquals(original, workspace.snapshot.value)
    }

    @Test
    fun newDescendantsInheritCompletionAndRequireRestoringTheAncestor() = runBlocking {
        val workspace = InMemoryWorkspace()
        workspace.editTask(newTask("报告", listOf("核对数据")))
        workspace.setTaskCompleted(workspace.snapshot.value.tasks.first().reference, true)
        val child = workspace.snapshot.value.tasks.last()
        workspace.editTask(newTask(child.title, listOf("核对来源")).copy(task = child.reference))
        val grandchild = workspace.snapshot.value.tasks.last()

        assertTrue(workspace.snapshot.value.tasks.all { it.done })
        assertEquals(
            TaskResult.Failed(TaskError.ParentCompleted),
            workspace.setTaskCompleted(grandchild.reference, false),
        )
        workspace.setTaskCompleted(workspace.snapshot.value.tasks.first().reference, false)
        assertFalse(workspace.snapshot.value.tasks.any { it.done })
        val branch = workspace.snapshot.value.tasks.first { it.id == child.id }
        val request = TaskTree(workspace.snapshot.value.tasks).deletionRequest(branch.reference)
        assertEquals(setOf(branch.id, grandchild.id), workspace.deleteTasks(listOf(request)).removedIds.toSet())
        assertEquals(listOf("报告"), workspace.snapshot.value.tasks.map { it.title })
    }

    @Test
    fun concurrentEditsAndRetriedCreationDoNotDuplicateSteps() = runBlocking {
        val workspace = InMemoryWorkspace()
        val creation = newTask("报告", listOf("原步骤"))
        workspace.editTask(creation)
        workspace.editTask(creation)
        val root = workspace.snapshot.value.tasks.first()
        val edit = newTask("报告", listOf("补充步骤")).copy(task = root.reference)

        assertEquals(TaskResult.Saved, workspace.editTask(edit))
        assertEquals(TaskResult.Failed(TaskError.Changed), workspace.editTask(edit))
        assertEquals(listOf("报告", "原步骤", "补充步骤"), workspace.snapshot.value.tasks.map { it.title })
    }

    private fun newTask(name: String, steps: List<String>) = TaskEdit(null, name, "", null, null, null, steps)
}
