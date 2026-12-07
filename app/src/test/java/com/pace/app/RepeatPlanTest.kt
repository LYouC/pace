package com.pace.app

import com.pace.app.data.InMemoryWorkspace
import com.pace.app.domain.WorkspaceSnapshot
import com.pace.app.domain.Arrangement
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.RepeatEvent
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.RepeatSchedule
import com.pace.app.domain.Task
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskDeletionRequest
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TodayAction
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatPlanTest {
    private val monday = LocalDate.of(2026, 11, 30)
    private val weekly = RepeatRule(RepeatFrequency.Weekly, setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))

    @Test
    fun weeklyBackfillRecordsBothDatesAndCannotModifyAnOldRoundAfterTheNextRound() = runBlocking {
        var local = monday
        val root = Task("study", "学习", repeatSchedule = RepeatSchedule(weekly, monday))
        val child = Task("read", "读文章", parentId = root.id)
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(tasks = listOf(root, child))) { local }
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(child.reference, local, TodayAction.Enqueue))
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(child.reference, true, monday))
        local = monday.plusDays(2)
        assertTrue(workspace.plan(local).displayTask(child).done)
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(root.reference, true, monday))
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(root.reference, true, monday))
        val completed = workspace.plan(local).completed(root.id).single()
        assertEquals(monday, completed.due)
        assertEquals(local, completed.completedOn)
        assertTrue(workspace.plan(local).displayedArrangements().isEmpty())
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(root.reference, false, monday))
        assertFalse(workspace.plan(local).displayTask(child).done)
        local = monday.plusDays(3)
        assertEquals(local, workspace.plan(local).status(root)?.due)
        assertEquals(
            TaskResult.Failed(TaskError.RepeatUnavailable),
            workspace.operations.setTaskCompleted(root.reference, true, monday),
        )
    }

    @Test
    fun rangeFinalRoundRemainsAvailableForBackfillAfterTheRange() = runBlocking {
        var local = monday
        val finalDay = monday.plusDays(2)
        val rule = RepeatRule(RepeatFrequency.DateRange, start = monday.plusDays(1), end = finalDay)
        val root = Task("study", "学习", repeatSchedule = RepeatSchedule(rule, monday))
        val step = Task("read", "阅读", parentId = root.id)
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(
            tasks = listOf(root, step), arrangements = listOf(Arrangement(finalDay, step.id, 0, step.title)),
        )) { local }
        assertNull(workspace.plan(local).status(root)?.due)
        assertFalse(workspace.plan(local).status(root)!!.canAct)
        assertFalse(workspace.plan(local).status(root)!!.ended)
        local = finalDay
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(step.reference, true, finalDay))
        assertFalse(workspace.plan(local).status(step)!!.ended)
        local = finalDay.plusDays(1)
        assertEquals(finalDay, workspace.plan(local).status(root)?.due)
        assertFalse(workspace.plan(local).status(root)!!.ended)
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(root.reference, true, finalDay))
        assertNull(workspace.plan(local).status(root)?.nextDue)
        assertTrue(workspace.plan(local).status(root)!!.ended)
        assertTrue(workspace.plan(local).status(step)!!.ended)
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(root.reference, false, finalDay))
        assertEquals(finalDay, workspace.plan(local).status(root)?.due)
        assertTrue(workspace.plan(local).status(root)!!.canAct)
        assertFalse(workspace.plan(local).status(root)!!.ended)
        assertEquals(0, workspace.plan(local).status(step)?.progress)

        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(root.reference, local, RepeatAction.Stop))
        val stopped = workspace.snapshot.value.tasks.first { it.id == root.id }
        assertFalse(workspace.plan(local).status(stopped)!!.ended)
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(stopped.reference, local, RepeatAction.Resume))
        val resumed = workspace.snapshot.value.tasks.first { it.id == root.id }
        val expired = requireNotNull(workspace.plan(local).status(resumed))
        assertTrue(expired.ended)
        assertFalse(expired.canAct)
        assertNull(expired.due)
        assertTrue(workspace.plan(local).displayedArrangements().isEmpty())
    }

    @Test
    fun sameDayDeferralSkipRuleChangeAndStopPreserveProgress() = runBlocking {
        val root = Task("study", "学习", repeatSchedule = RepeatSchedule(weekly, monday))
        val arrangement = Arrangement(monday, root.id, 0, "核对两页资料")
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(tasks = listOf(root), arrangements = listOf(arrangement))) { monday }
        assertEquals(TaskResult.Saved, workspace.operations.setProgress(root.reference, 2, monday))
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(root.reference, monday, TodayAction.Defer))
        assertEquals(arrangement.copy(deferredByTaskId = root.id), workspace.plan(monday).displayedArrangements().single())
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(root.reference, monday, TodayAction.Enqueue))
        val requeued = workspace.plan(monday).displayedArrangements().single()
        assertEquals(arrangement.scope, requeued.scope)
        assertFalse(requeued.deferred)
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(root.reference, monday, RepeatAction.Skip))
        assertTrue(workspace.plan(monday).displayedArrangements().isEmpty())
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(root.reference, monday, RepeatAction.UndoSkip))
        assertEquals(listOf(requeued), workspace.plan(monday).displayedArrangements())
        val excluded = weekly.copy(weekdays = setOf(DayOfWeek.THURSDAY))
        assertEquals(TaskResult.Saved, workspace.operations.editTask(edit(root, excluded)))
        assertTrue(workspace.plan(monday).displayedArrangements().isEmpty())
        val rescheduled = workspace.snapshot.value.tasks.first()
        assertEquals(TaskResult.Saved, workspace.operations.editTask(edit(rescheduled, weekly)))
        val restored = workspace.snapshot.value.tasks.first()
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(restored.reference, monday, RepeatAction.Stop))
        assertTrue(workspace.plan(monday).displayedArrangements().isEmpty())
        val stopped = workspace.snapshot.value.tasks.first()
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(stopped.reference, monday, RepeatAction.Resume))
        assertEquals(2, workspace.plan(monday).displayTask(stopped).progress)
        assertEquals(listOf(requeued), workspace.plan(monday).displayedArrangements())
        assertTrue(workspace.plan(monday).completed(root.id).isEmpty())
    }

    @Test
    fun stoppedCompletedRoundRemainsInHistoryAndResumeUsesOnlyTheNewDay() = runBlocking {
        var local = monday
        val root = Task("study", "学习", repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), monday))
        val step = Task("read", "阅读", parentId = root.id)
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(tasks = listOf(root, step))) { local }
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(step.reference, local, TodayAction.Enqueue))
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(step.reference, true, local))
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(root.reference, true, local))
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(root.reference, local, RepeatAction.Stop))

        val stopped = workspace.snapshot.value.tasks.first { it.id == root.id }
        val stoppedToday = workspace.plan(local)
        assertTrue(stoppedToday.status(stopped)!!.stopped)
        assertFalse(stoppedToday.status(stopped)!!.canAct)
        assertTrue(stoppedToday.displayTask(stopped).done)
        assertTrue(stoppedToday.displayTask(step).done)
        assertTrue(stoppedToday.displayedArrangements().isNotEmpty())

        local = monday.plusDays(1)
        val reopened = InMemoryWorkspace(workspace.snapshot.value) { local }
        assertTrue(reopened.plan(local).displayedArrangements().isEmpty())
        assertEquals(monday, reopened.plan(local).completed(root.id).single().completedOn)
        local = monday.plusDays(2)
        assertEquals(TaskResult.Saved, reopened.operations.changeRepeat(stopped.reference, local, RepeatAction.Resume))
        val resumed = reopened.snapshot.value.tasks.first { it.id == root.id }
        val today = reopened.plan(local)
        assertEquals(local, today.status(resumed)?.due)
        assertEquals(0, today.displayTask(resumed).progress)
        assertEquals(local, today.displayedArrangements().single().date)
        assertEquals(monday, today.completed(root.id).single().completedOn)
        assertEquals(listOf(monday), reopened.snapshot.value.repeatEvents.map { it.due }.distinct())

        assertTrue(reopened.operations.deleteTasks(listOf(TaskDeletionRequest(resumed.reference, listOf(step.reference)))).errors.isEmpty())
        assertTrue(reopened.snapshot.value.tasks.isEmpty())
        assertTrue(reopened.snapshot.value.repeatEvents.isEmpty())
        assertTrue(reopened.snapshot.value.arrangements.isEmpty())
    }

    @Test
    fun completingAndRestoringRepeatTreePreservesOlderRoundsAndStepWeights() = runBlocking {
        val sunday = monday.minusDays(1)
        val daily = RepeatRule(RepeatFrequency.Daily)
        val root = Task("root", "复习", repeatSchedule = RepeatSchedule(daily, sunday))
        val branch = Task("branch", "阅读", parentId = root.id, weight = 37)
        val leaf = Task("leaf", "核对笔记", parentId = branch.id, weight = 23)
        val skipped = Task("skipped", "整理错题", parentId = branch.id, weight = 40)
        val olderEvents = listOf(RepeatEvent(root.id, sunday, 4, sunday), RepeatEvent(leaf.id, sunday, 2))
        val arrangements = listOf(branch, leaf, skipped).mapIndexed { index, task ->
            Arrangement(monday, task.id, index.toLong(), task.title)
        }
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(
            tasks = listOf(root, branch, leaf, skipped), repeatEvents = olderEvents, arrangements = arrangements,
        )) { monday }

        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(leaf.reference, true, monday))
        assertFalse(workspace.plan(monday).displayTask(branch).done)
        assertFalse(workspace.plan(monday).displayTask(root).done)
        assertEquals(listOf(olderEvents.first()), workspace.plan(monday).completed(root.id))
        assertEquals(TaskResult.Failed(TaskError.RepeatUnavailable), workspace.operations.editTask(edit(leaf, weekly)))
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(skipped.reference, monday, RepeatAction.Skip))
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(branch.reference, monday, RepeatAction.Skip))
        assertTrue(workspace.plan(monday).status(leaf)!!.skipped)
        assertFalse(workspace.plan(monday).displayedArrangements().any { it.taskId == leaf.id })
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(root.reference, true, monday))
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(root.reference, true, monday))
        val adding = edit(root, daily).copy(steps = listOf("汇总"))
        assertEquals(TaskResult.Saved, workspace.operations.editTask(adding))

        val completed = workspace.plan(monday)
        val tasks = workspace.snapshot.value.tasks
        assertTrue(tasks.all { completed.displayTask(it).done })
        assertEquals(listOf(monday, sunday), completed.completed(root.id).map(RepeatEvent::due))
        assertFalse(completed.status(skipped)!!.skipped)
        assertFalse(completed.status(skipped)!!.directlySkipped)
        assertTrue(completed.displayedArrangements().containsAll(arrangements))
        assertEquals(TaskResult.Failed(TaskError.ParentCompleted), workspace.operations.setTaskCompleted(leaf.reference, false, monday))

        val rootAfterAdd = tasks.first { it.id == root.id }
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(rootAfterAdd.reference, false, monday))
        val restored = workspace.plan(monday)
        assertTrue(tasks.all { restored.displayTask(it).progress == 0 })
        assertTrue(restored.status(branch)!!.directlySkipped)
        assertTrue(restored.status(skipped)!!.directlySkipped)
        assertEquals(olderEvents, workspace.snapshot.value.repeatEvents.filter { it.due == sunday })
        assertEquals(listOf(olderEvents.first()), restored.completed(root.id))
        assertEquals(listOf(37, 23, 40), workspace.snapshot.value.tasks.mapNotNull(Task::weight))
    }

    @Test
    fun skippingImplicitRoundKeepsItsSlotThroughOtherQueueEditsAndReopen() = runBlocking {
        val routine = RepeatSchedule(weekly, monday)
        val first = Task("first", "学习", repeatSchedule = routine)
        val skipped = Task("skipped", "运动", repeatSchedule = routine)
        val third = Task("third", "整理桌面", repeatSchedule = routine)
        val extra = Task("extra", "回复邮件")
        val initial = WorkspaceSnapshot(tasks = listOf(first, skipped, third, extra))
        val workspace = InMemoryWorkspace(initial) { monday }
        assertEquals(TaskResult.Saved, workspace.operations.setProgress(skipped.reference, 2, monday))
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(skipped.reference, monday, RepeatAction.Skip))
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(third.reference, monday, TodayAction.Earlier))
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(extra.reference, monday, TodayAction.Enqueue))

        val reopened = InMemoryWorkspace(workspace.snapshot.value) { monday }
        assertEquals(TaskResult.Saved, reopened.operations.changeRepeat(skipped.reference, monday, RepeatAction.UndoSkip))
        val restored = reopened.plan(monday).displayedArrangements().sortedBy(Arrangement::position)
        assertEquals(listOf(third.id, skipped.id, first.id, extra.id), restored.map(Arrangement::taskId))
        assertEquals(2, reopened.plan(monday).displayTask(skipped).progress)
        assertTrue(reopened.plan(monday).completed(skipped.id).isEmpty())
    }

    @Test
    fun manualSkipCountsRemovedArrangementsAndReturnsOnlyCommittedTargetsForUndo() = runBlocking {
        val schedule = RepeatSchedule(weekly, monday)
        val root = Task("root", "例行检查", repeatSchedule = schedule)
        val branch = Task("branch", "检查文件", parentId = root.id)
        val nested = Task("nested", "核对日期", parentId = branch.id)
        val hidden = Task("hidden", "待后续检查", parentId = root.id)
        val other = Task("other", "独立重复任务", repeatSchedule = schedule)
        val queued = listOf(root, branch, nested, hidden, other).mapIndexed { index, task ->
            Arrangement(monday, task.id, index.toLong(), "${task.title}的范围")
        }
        val future = Arrangement(monday.plusDays(3), root.id, 0, "下次范围")
        val progress = RepeatEvent(branch.id, monday, progress = 2)
        val skippedEarlier = RepeatEvent(hidden.id, monday, skipped = true)
        val original = WorkspaceSnapshot(
            tasks = listOf(root, branch, nested, hidden, other),
            arrangements = queued + future,
            repeatEvents = listOf(progress, skippedEarlier),
        )
        val workspace = InMemoryWorkspace(original) { monday }

        val expired = workspace.operations.setTodaySkipped(listOf(root.reference), monday.minusDays(1), true)
        assertEquals(listOf(TaskError.DateChanged), expired.errors)
        assertEquals(original, workspace.readSnapshot())

        val result = workspace.operations.setTodaySkipped(
            listOf(root.reference, nested.reference, other.reference.copy(version = -1)), monday, true,
        )
        assertEquals(listOf(root.reference), result.applied)
        assertEquals(3, result.removedArrangements)
        assertEquals(listOf(TaskError.RepeatUnavailable, TaskError.Changed), result.errors)
        assertEquals(listOf(queued.last()), workspace.plan(monday).displayedArrangements())
        assertEquals(original.arrangements, workspace.readSnapshot().arrangements)

        val undone = workspace.operations.setTodaySkipped(result.applied, monday, false)
        assertEquals(result.applied, undone.applied)
        assertTrue(undone.errors.isEmpty())
        assertEquals(queued.filterNot { it.taskId == hidden.id }, workspace.plan(monday).displayedArrangements())
        assertEquals(2, workspace.plan(monday).status(branch)?.progress)
        assertTrue(workspace.plan(monday).status(hidden)!!.directlySkipped)
    }

    @Test
    fun skippedRoundCannotBecomeOverdueBetweenScheduledDays() = runBlocking {
        var local = monday
        val task = Task("review", "复习", repeatSchedule = RepeatSchedule(weekly, monday))
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(tasks = listOf(task))) { local }
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(task.reference, local, RepeatAction.Skip))

        local = monday.plusDays(1)
        val skipped = requireNotNull(workspace.plan(local).status(task))
        assertTrue(skipped.skipped)
        assertFalse(skipped.directlySkipped)
        assertFalse(skipped.canAct)
        assertEquals(monday.plusDays(3), skipped.nextDue)
        assertEquals(
            TaskResult.Failed(TaskError.RepeatUnavailable),
            workspace.operations.setTaskCompleted(task.reference, true, monday),
        )

        local = monday.plusDays(3)
        val nextRound = requireNotNull(workspace.plan(local).status(task))
        assertFalse(nextRound.skipped)
        assertTrue(nextRound.canAct)
        assertEquals(0, nextRound.progress)
    }

    @Test
    fun removingLastStepRestartsManualProgressOfUnfinishedRoundOnly() = runBlocking {
        val task = Task("review", "复习", repeatSchedule = RepeatSchedule(weekly, monday))
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(tasks = listOf(task))) { monday }
        assertEquals(TaskResult.Saved, workspace.operations.setProgress(task.reference, 3, monday))
        assertEquals(TaskResult.Saved, workspace.operations.editTask(edit(task, weekly).copy(steps = listOf("核对笔记"))))
        val beforeDelete = workspace.snapshot.value.tasks
        val root = beforeDelete.first()
        assertTrue(workspace.operations.deleteTasks(listOf(TaskDeletionRequest(beforeDelete.last().reference, emptyList()))).errors.isEmpty())
        assertEquals(0, workspace.plan(monday).displayTask(root).progress)

        val leaf = workspace.snapshot.value.tasks.single()
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(leaf.reference, true, monday))
        assertEquals(TaskResult.Saved, workspace.operations.editTask(edit(leaf, weekly).copy(steps = listOf("整理错题"))))
        val latestStep = workspace.snapshot.value.tasks.last()
        assertTrue(workspace.operations.deleteTasks(listOf(TaskDeletionRequest(latestStep.reference, emptyList()))).errors.isEmpty())
        assertEquals(4, workspace.plan(monday).displayTask(leaf).progress)
        assertEquals(1, workspace.plan(monday).completed(leaf.id).size)
    }

    private fun edit(task: Task, rule: RepeatRule) =
        TaskEdit(task.reference, task.title, task.description, task.importance, null, null, emptyList(), repeatRule = rule)

    private fun InMemoryWorkspace.plan(date: LocalDate) = snapshot.value.let {
        RepeatPlan(it.tasks, it.repeatEvents, it.arrangements, date)
    }
}
