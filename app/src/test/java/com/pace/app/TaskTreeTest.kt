package com.pace.app

import com.pace.app.data.InMemoryWorkspace
import com.pace.app.domain.WorkspaceSnapshot
import com.pace.app.domain.Task
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TaskTree
import com.pace.app.ui.parseStepWeight
import com.pace.app.ui.topLevelTaskCount
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskTreeTest {
    @Test
    fun taskHeadingCountsOnlyVisibleTopLevelTasks() {
        val parent = Task("parent", "日常计划")
        val steps = List(4) { Task("step$it", "步骤$it", parentId = parent.id) }
        val tasks = TaskTree(listOf(parent, Task("other", "练习")) + steps).orderedTasks()

        assertEquals(2, tasks.topLevelTaskCount())
        assertEquals(1, listOf(parent, steps.first()).topLevelTaskCount())
        assertEquals(0, steps.topLevelTaskCount())
    }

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
        assertEquals(TaskResult.Saved, workspace.operations.editTask(newTask("报告", listOf("核对数据"))))
        val original = workspace.snapshot.value
        val root = original.tasks.first()
        val result = workspace.operations.editTask(
            newTask("周报", listOf("整理表格", "字".repeat(201))).copy(task = root.reference),
        )

        assertEquals(TaskResult.Failed(TaskError.TitleTooLong), result)
        assertEquals(original, workspace.snapshot.value)
    }

    @Test
    fun completedTaskCanStillAddDirectSteps() = runBlocking {
        val workspace = InMemoryWorkspace()
        workspace.operations.editTask(newTask("报告", listOf("核对数据")))
        workspace.operations.setTaskCompleted(workspace.snapshot.value.tasks.first().reference, true)
        val root = workspace.snapshot.value.tasks.first()
        assertEquals(TaskResult.Saved, workspace.operations.editTask(newTask(root.title, listOf("核对来源")).copy(task = root.reference)))
        val child = workspace.snapshot.value.tasks.last()

        assertEquals(root.id, child.parentId)
        assertTrue(workspace.snapshot.value.tasks.all { it.done })
        assertEquals(
            TaskResult.Failed(TaskError.ParentCompleted),
            workspace.operations.setTaskCompleted(child.reference, false),
        )
    }

    @Test
    fun addingStepsToAStepRejectsTheEntireEdit() = runBlocking {
        val workspace = InMemoryWorkspace()
        workspace.operations.editTask(newTask("报告", listOf("核对数据")))
        val original = workspace.snapshot.value
        val child = original.tasks.last()
        val edit = newTask("修改名称", listOf("核对来源")).copy(task = child.reference)
        assertEquals(TaskResult.Failed(TaskError.StepNestingUnavailable), workspace.operations.editTask(edit))
        assertEquals(original, workspace.snapshot.value)
    }

    @Test
    fun existingNestedStepsStillSupportEditingRestoringAndDeleting() = runBlocking {
        val root = Task("root", "报告", progress = 4)
        val child = Task("step", "核对数据", parentId = root.id, progress = 4)
        val grandchild = Task("legacy", "核对来源", parentId = child.id, progress = 4)
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(tasks = listOf(root, child, grandchild)))
        assertEquals(TaskResult.Saved, workspace.operations.editTask(newTask("核对新来源", emptyList()).copy(task = grandchild.reference)))
        assertEquals(child.id, workspace.snapshot.value.tasks.last().parentId)
        workspace.operations.setTaskCompleted(workspace.snapshot.value.tasks.first().reference, false)
        assertFalse(workspace.snapshot.value.tasks.any { it.done })
        val branch = workspace.snapshot.value.tasks.first { it.id == child.id }
        val request = TaskTree(workspace.snapshot.value.tasks).deletionRequest(branch.reference)
        assertEquals(setOf(branch.id, grandchild.id), workspace.operations.deleteTasks(listOf(request)).removedIds.toSet())
        assertEquals(listOf("报告"), workspace.snapshot.value.tasks.map { it.title })
    }

    @Test
    fun concurrentEditsAndRetriedCreationDoNotDuplicateSteps() = runBlocking {
        val workspace = InMemoryWorkspace()
        val creation = newTask("报告", listOf("原步骤"))
        workspace.operations.editTask(creation)
        workspace.operations.editTask(creation)
        val root = workspace.snapshot.value.tasks.first()
        val edit = newTask("报告", listOf("补充步骤")).copy(task = root.reference)

        assertEquals(TaskResult.Saved, workspace.operations.editTask(edit))
        assertEquals(TaskResult.Failed(TaskError.Changed), workspace.operations.editTask(edit))
        assertEquals(listOf("报告", "原步骤", "补充步骤"), workspace.snapshot.value.tasks.map { it.title })
    }

    private fun newTask(name: String, steps: List<String>) = TaskEdit(null, name, "", null, null, null, steps)
}
