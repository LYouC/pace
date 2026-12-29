package com.pace.app

import com.pace.app.data.InMemoryWorkspace
import com.pace.app.domain.WorkspaceSnapshot
import com.pace.app.domain.Arrangement
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.RepeatSchedule
import com.pace.app.domain.Task
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TaskTree
import com.pace.app.domain.TodayAction
import com.pace.app.domain.TodayGroup
import com.pace.app.domain.TodayPlan
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TodayPlanTest {
    private val date = LocalDate.of(2026, 12, 3)

    @Test
    fun pendingCreationAppendsOnlyTheRootAndRetryKeepsItsPosition() = runBlocking {
        val first = Task("first", "准备资料")
        val entry = Arrangement(date, first.id, 3, first.title, focused = true)
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(listOf(first), arrangements = listOf(entry))) { date }
        val edit = TaskEdit(null, "写报告", "", null, date, date, listOf("列提纲"), enqueueOnCreate = true)

        assertEquals(TaskResult.Saved, workspace.operations.editTask(edit))
        val saved = workspace.readSnapshot()
        assertEquals(listOf(entry, Arrangement(date, edit.newTaskId, 4, edit.title)), saved.arrangements)
        val plan = workspace.operations.read(date).plan
        assertEquals(listOf(first.id, edit.newTaskId), plan.pendingGroups.map { it.root.id })
        assertTrue(plan.recentGroups.isEmpty())
        assertEquals(edit.newTaskId, saved.tasks.single { it.title == "列提纲" }.parentId)
        assertEquals(TaskResult.Saved, workspace.operations.editTask(edit))
        assertEquals(saved, workspace.readSnapshot())
    }

    @Test
    fun pendingCreationRespectsEditedDatesAndNormalCreationDoesNotEnqueue() = runBlocking {
        val workspace = InMemoryWorkspace { date }
        val normal = TaskEdit(null, "普通任务", "", null, date, date, emptyList())
        assertEquals(TaskResult.Saved, workspace.operations.editTask(normal))
        val tomorrow = date.plusDays(1)
        val pending = TaskEdit(null, "整理资料", "", null, tomorrow, null, emptyList(), enqueueOnCreate = true)
        assertEquals(TaskResult.Saved, workspace.operations.editTask(pending))
        val plan = workspace.operations.read(date).plan
        assertEquals(normal.newTaskId, plan.recentGroups.single().root.id)
        val task = plan.pendingGroups.single().root
        assertEquals(tomorrow, task.expectedStart)
        assertNull(task.expectedEnd)
        assertEquals(date, plan.arrangement(task)?.date)
    }

    @Test
    fun pendingCreationLeavesInvalidCompletedAndRepeatingTasksOutOfTheStoredQueue() = runBlocking {
        val workspace = InMemoryWorkspace { date }
        val edit = TaskEdit(null, "整理资料", "", null, date, date, emptyList(), enqueueOnCreate = true)
        assertEquals(TaskResult.Failed(TaskError.InvalidDates),
            workspace.operations.editTask(edit.copy(expectedEnd = date.minusDays(1))))
        assertEquals(WorkspaceSnapshot(), workspace.readSnapshot())
        assertEquals(TaskResult.Saved, workspace.operations.editTask(edit.copy(progress = 4)))
        val daily = TaskEdit(null, "读书", "", null, null, null, emptyList(),
            repeatRule = RepeatRule(RepeatFrequency.Daily), enqueueOnCreate = true)
        assertEquals(TaskResult.Saved, workspace.operations.editTask(daily))
        assertTrue(workspace.readSnapshot().arrangements.isEmpty())
        val plan = workspace.operations.read(date).plan
        assertEquals(edit.newTaskId, plan.completedGroups.single().root.id)
        assertEquals(daily.newTaskId, plan.pendingGroups.single().root.id)
    }

    @Test
    fun moveToTodayShiftsBothDatesAcrossLeapDayAndKeepsTheOriginalQueueEntry() = runBlocking {
        val start = LocalDate.of(2024, 2, 28)
        val task = Task("report", "报告", expectedStart = start, expectedEnd = LocalDate.of(2024, 3, 1),
            version = 3, showProgress = true, description = "草稿")
        val step = Task("step", "整理资料", parentId = task.id, progress = 4)
        val entry = Arrangement(date.minusDays(2), task.id, 5, "核对数据", focused = true)
        val before = WorkspaceSnapshot(listOf(task, step), arrangements = listOf(entry))
        val workspace = InMemoryWorkspace(before) { date }

        assertTrue(task.canMoveToToday(date))
        assertEquals(TaskResult.Saved, workspace.operations.moveToToday(task.reference, date))
        val moved = task.copy(expectedStart = date, expectedEnd = date.plusDays(2), version = 4)
        assertEquals(before.copy(tasks = listOf(moved, step)), workspace.readSnapshot())
        assertEquals(moved, workspace.operations.read(date).plan.pendingGroups.single().root)
    }

    @Test
    fun moveToTodayBringsFutureDatesForwardWithoutCreatingAnEndOrQueueEntry() = runBlocking {
        val start = date.plusDays(40)
        for (days in listOf(null, 0L, 5L)) {
            val task = Task("report", "报告", expectedStart = start, expectedEnd = days?.let(start::plusDays), progress = 2)
            val workspace = InMemoryWorkspace(WorkspaceSnapshot(listOf(task))) { date }
            assertEquals(TaskResult.Saved, workspace.operations.moveToToday(task.reference, date))
            val moved = task.copy(expectedStart = date, expectedEnd = days?.let(date::plusDays), version = 1)
            assertEquals(moved, workspace.operations.read(date).plan.recentGroups.single().root)
            assertTrue(workspace.readSnapshot().arrangements.isEmpty())
        }
    }

    @Test
    fun moveToTodayRejectsMissingStartIneligibleTasksAndStaleCommands() = runBlocking {
        val task = Task("report", "报告", expectedStart = date.minusDays(1))
        val ineligible = listOf(
            task.copy(id = "endOnly", expectedStart = null, expectedEnd = date.plusDays(1)),
            task.copy(id = "undated", expectedStart = null),
            task.copy(id = "today", expectedStart = date),
            task.copy(id = "step", parentId = task.id),
            task.copy(id = "repeat", repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), date)),
        )
        val before = WorkspaceSnapshot(ineligible + task)
        val workspace = InMemoryWorkspace(before) { date }
        for (other in ineligible) {
            assertTrue(!other.canMoveToToday(date))
            assertEquals(TaskResult.Failed(TaskError.ArrangementUnavailable),
                workspace.operations.moveToToday(other.reference, date))
        }
        assertEquals(TaskResult.Failed(TaskError.DateChanged),
            workspace.operations.moveToToday(task.reference, date.minusDays(1)))
        assertEquals(TaskResult.Failed(TaskError.Changed),
            workspace.operations.moveToToday(task.reference.copy(version = 1), date))
        assertEquals(before, workspace.readSnapshot())
    }

    @Test
    fun expectedIntervalIncludesBothEndsAndMiddleWithoutQueueEntries() {
        val task = Task("report", "报告", expectedStart = date.minusDays(1), expectedEnd = date.plusDays(1))
        for (day in listOf(date.minusDays(1), date, date.plusDays(1))) {
            val plan = TodayPlan(listOf(task), emptyList(), day)
            assertEquals(task, plan.recentGroups.single().root)
            assertTrue(plan.pendingGroups.isEmpty())
        }
        assertTrue(TodayPlan(listOf(task), emptyList(), date.plusDays(2)).recentGroups.isEmpty())
        assertTrue(TodayPlan(listOf(task.copy(progress = 4)), emptyList(), date).completedGroups.isEmpty())
    }

    @Test
    fun completedTodayUsesActualDayAndOnlyWholeTasksRegardlessOfArrangement() = runBlocking {
        val queued = Task("queued", "提交报告")
        val step = Task("step", "整理数据", parentId = queued.id)
        val unplanned = Task("unplanned", "预约")
        val dated = Task("dated", "核对", expectedStart = date, expectedEnd = date.plusDays(1))
        val entry = Arrangement(date.minusDays(1), queued.id, 0, "写报告")
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(
            listOf(queued, step, unplanned, dated), arrangements = listOf(entry),
        )) { date }.operations

        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(step.reference, true))
        assertTrue(workspace.read(date).plan.completedGroups.isEmpty())
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(unplanned.reference, true))
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(queued.reference, true))
        assertEquals(TaskResult.Saved, workspace.setProgress(dated.reference, 4))
        val plan = workspace.read(date).plan
        assertTrue(plan.pendingGroups.isEmpty())
        assertTrue(plan.recentGroups.isEmpty())
        assertEquals(listOf("dated", "queued", "unplanned"), plan.completedGroups.flatMap { it.rows }.map { it.id })
        assertTrue(workspace.read(date.plusDays(1)).plan.completedGroups.isEmpty())

        val completed = plan.completedGroups[1].root
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(completed.reference, false))
        val restored = workspace.read(date).plan
        assertEquals(listOf(0, 0), restored.pendingGroups.single().rows.map { it.progress })
        assertEquals(entry, restored.arrangement(queued))
        assertEquals(listOf("dated", "unplanned"), restored.completedGroups.map { it.root.id })
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(restored.pendingGroups.single().root.reference, true))
        assertEquals("queued", workspace.read(date).plan.completedGroups.first().root.id)
    }

    @Test
    fun lateRepeatAndOrdinaryCompletionsShareOrderAndRestoreByDueDate() = runBlocking {
        val due = date.minusDays(1)
        val rule = RepeatRule(RepeatFrequency.Weekly, setOf(DayOfWeek.WEDNESDAY))
        val weekly = Task("weekly", "复盘", repeatSchedule = RepeatSchedule(rule, due))
        val daily = Task("daily", "运动", repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), due))
        val once = Task("once", "预约")
        val workspace = InMemoryWorkspace(WorkspaceSnapshot(listOf(weekly, once, daily))) { date }.operations

        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(daily.reference, true, date))
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(once.reference, true))
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(weekly.reference, true, due))
        assertEquals(listOf("weekly", "once", "daily"), workspace.read(date).plan.completedGroups.map { it.root.id })
        assertTrue(workspace.read(date.plusDays(1)).plan.completedGroups.isEmpty())
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(weekly.reference, false, due))
        assertEquals(listOf("once", "daily"), workspace.read(date).plan.completedGroups.map { it.root.id })
        assertTrue(workspace.read(date).plan.pendingGroups.isEmpty())
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(daily.reference, false, date))
        assertEquals("daily", workspace.read(date).plan.pendingGroups.single().root.id)
    }

    @Test
    fun latestUnfinishedOrdinaryArrangementCarriesUntilDeferredOrCompleted() = runBlocking {
        val task = Task("carry", "继续整理材料", expectedStart = date, progress = 2)
        val done = Task("done", "已完成", progress = 4)
        val deferred = Task("deferred", "已暂移")
        val routine = Task("routine", "每天阅读", repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), date.minusDays(8)))
        val readingStep = Task("reading-step", "选一篇文章", parentId = routine.id)
        val older = Arrangement(date.minusDays(3), task.id, 0, "整理已有材料")
        val previous = Arrangement(date.minusDays(1), task.id, 0, "核对两条资料")
        val future = Arrangement(date.plusDays(1), task.id, 0, "汇总并提交")
        val tasks = listOf(task, done, deferred, routine, readingStep)
        val arrangements = listOf(older, previous, future,
            Arrangement(date.minusDays(1), done.id, 1, "已完成的范围"),
            Arrangement(date.minusDays(2), deferred.id, 2, "更早的范围"),
            Arrangement(date.minusDays(1), deferred.id, 2, "已暂移的范围", deferred = true),
            Arrangement(date.minusDays(1), routine.id, 3, "昨日阅读"),
            Arrangement(date.minusDays(1), readingStep.id, 4, "昨日选文"),
        )
        val plan = TodayPlan(tasks, arrangements, date)
        assertEquals(listOf(task), plan.pendingGroups.single().rows)
        assertTrue(plan.recentGroups.isEmpty())
        assertEquals(previous, plan.arrangement(task))
        assertTrue(TodayAction.Enqueue !in plan.actions(task))
        assertTrue(TodayPlan(tasks, arrangements, date.plusDays(1)).pendingGroups
            .single().root == task)

        val workspace = InMemoryWorkspace(WorkspaceSnapshot(tasks = tasks, arrangements = arrangements), today = { date })
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(task.reference, date, TodayAction.Defer))
        val deferredSnapshot = workspace.readSnapshot()
        val deferredPlan = TodayPlan(deferredSnapshot.tasks, deferredSnapshot.arrangements, date)
        assertTrue(deferredPlan.pendingGroups.none { task == it.root })
        assertEquals(listOf(task), deferredPlan.recentGroups.single().rows)
        assertTrue(TodayPlan(listOf(task), deferredSnapshot.arrangements - future, date.plusDays(1)).pendingGroups.isEmpty())

        assertEquals(TaskResult.Saved, workspace.operations.changeToday(task.reference, date, TodayAction.Enqueue))
        val result = workspace.readSnapshot()
        assertEquals(arrangements.toSet(), result.arrangements.filter { it.date != date }.toSet())
        assertEquals(task, result.tasks.single { it.id == task.id })
        val today = result.arrangements.single { it.date == date && it.taskId == task.id }
        assertEquals(previous.scope, today.scope)
        val updated = TodayPlan(result.tasks, result.arrangements, date)
        assertEquals(today, updated.arrangement(task))
        assertTrue(TodayAction.Enqueue !in updated.actions(task))
        assertEquals(TaskResult.Saved, workspace.operations.setTaskCompleted(task.reference, true))
        val completed = workspace.readSnapshot()
        assertTrue(TodayPlan(completed.tasks, completed.arrangements, date.plusDays(1)).pendingGroups.isEmpty())
    }

    @Test
    fun reordersCarriedParentWithItsStepWithoutRewritingDates() = runBlocking {
        val parent = Task("report", "报告")
        val step = Task("sources", "核对数据", parentId = parent.id)
        val current = Task("receipt", "整理发票")
        val earlier = Arrangement(date.minusDays(2), parent.id, 0, "核对三条数据")
        val workspace = InMemoryWorkspace(
            WorkspaceSnapshot(
                tasks = listOf(parent, step, current),
                arrangements = listOf(earlier, Arrangement(date, current.id, 0, current.title)),
            ),
            today = { date },
        )
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(parent.reference, date, TodayAction.Later))
        val snapshot = workspace.readSnapshot()
        val plan = TodayPlan(snapshot.tasks, snapshot.arrangements, date)
        assertEquals(listOf(current, parent), plan.pendingGroups.map(TodayGroup::root))
        assertEquals(earlier.date, plan.arrangement(parent)?.date)
        assertEquals(earlier.scope, plan.arrangement(parent)?.scope)
        assertTrue(snapshot.arrangements.none { it.taskId == step.id })
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(parent.reference, date, TodayAction.Focus))
        val focused = workspace.readSnapshot()
        assertEquals(parent.id, TodayPlan(focused.tasks, focused.arrangements, date).focusedId)
    }

    @Test
    fun restoreDeferredGroupKeepsScopeAndOrderAndLeavesFutureArrangement() = runBlocking {
        val task = Task("report", "报告", expectedStart = date)
        val child = Task("sources", "核对数据", parentId = task.id)
        val other = Task("receipt", "整理发票")
        val future = Arrangement(date.plusDays(1), task.id, 5, "提交报告")
        val workspace = InMemoryWorkspace(
            WorkspaceSnapshot(
                tasks = listOf(task, child, other),
                arrangements = listOf(
                    Arrangement(date, task.id, 0, "整理初稿"),
                    Arrangement(date, other.id, 1, "拍照"),
                    future,
                ),
            ),
            today = { date },
        )

        assertEquals(TaskResult.Saved, workspace.operations.changeToday(task.reference, date, TodayAction.Defer))
        val deferred = workspace.snapshot.value
        assertEquals(listOf(task, child), TodayPlan(deferred.tasks, deferred.arrangements, date).recentGroups.single().rows)
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(task.reference, date, TodayAction.Enqueue))
        val restored = workspace.snapshot.value.arrangements
        assertEquals(listOf(other.id, task.id), restored.filter { it.date == date }.sortedBy { it.position }.map { it.taskId })
        assertEquals(listOf("整理初稿"), restored.filter { it.date == date && it.taskId != other.id }.map { it.scope })
        assertTrue(future in restored)
        assertEquals(
            TaskResult.Failed(TaskError.DateChanged),
            workspace.operations.changeToday(task.reference, date.minusDays(1), TodayAction.Defer),
        )
    }

    @Test
    fun stepsFollowTheirParentAndCannotUseQueueActions() = runBlocking {
        for (schedule in listOf(null, RepeatSchedule(RepeatRule(RepeatFrequency.Daily), date))) {
            val root = Task("report", "报告", expectedStart = date, repeatSchedule = schedule)
            val step = Task("step", "核对数据", parentId = root.id)
            val arrangement = Arrangement(date, root.id, 0, "核对三条数据")
            val workspace = InMemoryWorkspace(WorkspaceSnapshot(listOf(root, step), arrangements = listOf(arrangement))) { date }

            for (action in TodayAction.entries) {
                assertEquals(TaskResult.Failed(TaskError.ArrangementUnavailable),
                    workspace.operations.changeToday(step.reference, date, action))
            }
            assertEquals(listOf(arrangement), workspace.readSnapshot().arrangements)
            assertEquals(listOf(root, step), workspace.operations.read(date).plan.pendingGroups.single().rows)
            assertEquals(TaskResult.Saved, workspace.operations.changeToday(root.reference, date, TodayAction.Defer))
            val deferred = workspace.operations.read(date)
            assertEquals(listOf(root, step), deferred.plan.recentGroups.single().rows)
            assertTrue(deferred.plan.pendingGroups.isEmpty())
            assertEquals(TaskResult.Saved, workspace.operations.changeToday(root.reference, date, TodayAction.Enqueue))
            assertEquals(arrangement.scope, workspace.readSnapshot().arrangements.single().scope)
        }
    }

    @Test
    fun groupMovementAndFocusPreserveStepsAndHideDuplicateCandidates() {
        val root = Task("report", "报告", expectedStart = date)
        val groupTask = Task("check", "核对", parentId = root.id)
        val second = Task("invoice", "发票")
        val tasks = listOf(root, groupTask, second)
        val queue = listOf(
            Arrangement(date, root.id, 0, root.title),
            Arrangement(date, second.id, 2, second.title),
        )
        val plan = TodayPlan(tasks, queue, date)
        assertTrue(plan.recentGroups.isEmpty())
        val moved = plan.change(root.reference, TodayAction.Later)
        val movedPlan = TodayPlan(tasks, moved, date)
        assertEquals(listOf(second, root), movedPlan.pendingGroups.map { it.root })
        assertEquals(listOf(root, groupTask), movedPlan.pendingGroups.last().rows)
        val focused = movedPlan.change(root.reference, TodayAction.Focus)
        assertEquals(listOf(root, second), TodayPlan(tasks, focused, date).pendingGroups.map { it.root })
        assertEquals(moved.map { it.position }, focused.map { it.position })
    }

    @Test
    fun undoingASkipKeepsTheNewFocusChosenWhileTheRepeatWasHidden() = runBlocking {
        val repeat = Task("routine", "每天阅读", repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), date))
        val other = Task("other", "检查报告")
        val dayQueue = listOf(
            Arrangement(date, repeat.id, 0, "阅读两页"),
            Arrangement(date, other.id, 1, "校对数字"),
        )
        val tomorrow = Arrangement(date.plusDays(1), repeat.id, 0, "读下一节", focused = true)
        val workspace = InMemoryWorkspace(
            WorkspaceSnapshot(tasks = listOf(repeat, other), arrangements = dayQueue + tomorrow),
            today = { date },
        )

        assertEquals(TaskResult.Saved, workspace.operations.changeToday(repeat.reference, date, TodayAction.Focus))
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(repeat.reference, date, RepeatAction.Skip))
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(other.reference, date, TodayAction.Focus))
        assertEquals(TaskResult.Saved, workspace.operations.changeRepeat(repeat.reference, date, RepeatAction.UndoSkip))

        val snapshot = workspace.readSnapshot()
        val repeats = RepeatPlan(snapshot.tasks, snapshot.repeatEvents, snapshot.arrangements, date)
        val plan = TodayPlan(snapshot.tasks.map(repeats::displayTask), repeats.displayedArrangements(), date)
        assertEquals(other.id, plan.focusedId)
        assertEquals(listOf(other, repeat), plan.pendingGroups.map { it.root })
        assertEquals((dayQueue.map { it.copy(focused = it.taskId == other.id) } + tomorrow).toSet(), snapshot.arrangements.toSet())
    }

    @Test
    fun movingAdjacentGroupsPreservesTheOtherGroupAndStepOrder() {
        val report = Task("report", "报告")
        val sources = Task("sources", "查资料", parentId = report.id)
        val draft = Task("draft", "写初稿", parentId = report.id)
        val invoice = Task("invoice", "报销")
        val scan = Task("scan", "扫描发票", parentId = invoice.id)
        val review = Task("review", "审阅材料")
        val tasks = listOf(report, sources, draft, invoice, scan, review)
        val queue = listOf(report, invoice, review).mapIndexed { index, task ->
            Arrangement(date, task.id, index.toLong(), "${task.title}的当日范围")
        }
        val future = Arrangement(date.plusDays(1), report.id, 0, "提交终稿")
        val before = TodayPlan(tasks, queue + future, date)

        val moved = before.change(report.reference, TodayAction.Later)
        val after = TodayPlan(tasks, moved, date)
        assertEquals(listOf(invoice, report, review), after.pendingGroups.map { it.root })
        assertEquals(listOf(invoice, scan), after.pendingGroups[0].rows)
        assertEquals(listOf(report, sources, draft), after.pendingGroups[1].rows)
        assertEquals(queue.filter { it.taskId !in setOf(report.id, invoice.id) }.toSet(),
            moved.filter { it.date == date && it.taskId !in setOf(report.id, invoice.id) }.toSet())
        assertEquals(queue.associate { it.taskId to it.scope }, moved.filter { it.date == date }.associate { it.taskId to it.scope })
        assertEquals(listOf(future), moved.filter { it.date != date })
        assertEquals((queue + future).toSet(), after.change(report.reference, TodayAction.Earlier).toSet())
    }

    @Test
    fun largeWorkspaceKeepsNestedRowsInTheirParentSection() {
        val groupCount = 1_800
        val tasks = mutableListOf<Task>()
        val arrangements = mutableListOf<Arrangement>()
        repeat(groupCount) { index ->
            val root = Task("task-$index", "任务 $index", expectedStart = date)
            val branch = Task("branch-$index", "准备", parentId = root.id)
            val queued = Task("queued-$index", "核对", parentId = root.id)
            val nested = Task("nested-$index", "准备材料", parentId = branch.id)
            val deferred = Task("deferred-$index", "提交", expectedStart = date)
            tasks += listOf(root, branch, queued, nested, deferred)
            arrangements += listOf(
                Arrangement(date, root.id, index * 4L, root.title),
                Arrangement(date, deferred.id, index * 4L + 3, deferred.title, deferred = true),
            )
        }

        val plan = TodayPlan(tasks, arrangements, date)
        assertEquals(groupCount, plan.pendingGroups.size)
        assertEquals(groupCount, plan.recentGroups.size)
        repeat(groupCount) { index ->
            val group = plan.pendingGroups[index]
            assertEquals(
                listOf("task-$index", "branch-$index", "nested-$index", "queued-$index"),
                group.rows.map(Task::id),
            )
            assertEquals(listOf("deferred-$index"), plan.recentGroups[index].rows.map(Task::id))
        }
    }

    @Test
    fun parentProgressCountsOnlyCompletedDirectSteps() {
        val root = Task("report", "报告")
        val first = Task("first", "第一步", parentId = root.id, weight = 40, progress = 2)
        val second = Task("second", "第二步", parentId = root.id, progress = 4)
        val third = Task("third", "第三步", parentId = root.id, progress = 4)
        val tree = TaskTree(listOf(root, first, second, third))
        assertEquals(29, tree.automaticWeight(second))
        assertEquals(58, tree.percent(root))
        assertEquals(98, TaskTree(listOf(root, first.copy(progress = 4), second, third)).percent(root))
        assertEquals(100, TaskTree(listOf(root, first, second, third)).percent(root.copy(progress = 4)))
    }
}
