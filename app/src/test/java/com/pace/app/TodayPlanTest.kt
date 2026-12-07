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
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TaskTree
import com.pace.app.domain.TodayAction
import com.pace.app.domain.TodayGroup
import com.pace.app.domain.TodayPlan
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TodayPlanTest {
    private val date = LocalDate.of(2026, 12, 3)

    @Test
    fun expectedIntervalIncludesBothEndsAndMiddleWithoutQueueEntries() {
        val task = Task("report", "报告", expectedStart = date.minusDays(1), expectedEnd = date.plusDays(1))
        for (day in listOf(date.minusDays(1), date, date.plusDays(1))) {
            val plan = TodayPlan(listOf(task), emptyList(), day)
            assertEquals(task, plan.recentGroups.single().root)
            assertTrue(plan.pendingGroups.isEmpty())
        }
        assertTrue(TodayPlan(listOf(task), emptyList(), date.plusDays(2)).recentGroups.isEmpty())
        assertEquals(
            task.id,
            TodayPlan(listOf(task.copy(progress = 4)), emptyList(), date).completedGroups.single().root.id,
        )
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
            Arrangement(date.minusDays(1), deferred.id, 2, "已暂移的范围", deferredByTaskId = deferred.id),
            Arrangement(date.minusDays(1), routine.id, 3, "昨日阅读"),
            Arrangement(date.minusDays(1), readingStep.id, 4, "昨日选文"),
        )
        val plan = TodayPlan(tasks, arrangements, date)
        assertEquals(listOf(task), plan.pendingGroups.single().assigned)
        assertTrue(plan.recentGroups.isEmpty())
        assertEquals(previous, plan.arrangement(task))
        assertTrue(TodayAction.Enqueue !in plan.actions(task))
        assertTrue(TodayPlan(tasks, arrangements, date.plusDays(1)).pendingGroups
            .single().assigned.contains(task))

        val workspace = InMemoryWorkspace(WorkspaceSnapshot(tasks = tasks, arrangements = arrangements), today = { date })
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(task.reference, date, TodayAction.Defer))
        val deferredSnapshot = workspace.readSnapshot()
        val deferredPlan = TodayPlan(deferredSnapshot.tasks, deferredSnapshot.arrangements, date)
        assertTrue(deferredPlan.pendingGroups.none { task in it.assigned })
        assertEquals(listOf(task), deferredPlan.recentGroups.single().assigned)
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
    fun reordersCarriedStepAndCurrentTaskWithoutRewritingTheirDates() = runBlocking {
        val parent = Task("report", "报告")
        val step = Task("sources", "核对数据", parentId = parent.id)
        val current = Task("receipt", "整理发票")
        val earlier = Arrangement(date.minusDays(2), step.id, 0, "核对三条数据")
        val workspace = InMemoryWorkspace(
            WorkspaceSnapshot(
                tasks = listOf(parent, step, current),
                arrangements = listOf(earlier, Arrangement(date, current.id, 0, current.title)),
            ),
            today = { date },
        )
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(step.reference, date, TodayAction.Later))
        val snapshot = workspace.readSnapshot()
        val plan = TodayPlan(snapshot.tasks, snapshot.arrangements, date)
        assertEquals(listOf(current, step), plan.pendingGroups.map(TodayGroup::root))
        assertEquals(earlier.date, plan.arrangement(step)?.date)
        assertEquals(earlier.scope, plan.arrangement(step)?.scope)
        assertTrue(snapshot.arrangements.none { it.taskId == step.id && it.date == date })
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(step.reference, date, TodayAction.Focus))
        val focused = workspace.readSnapshot()
        assertEquals(step.id, TodayPlan(focused.tasks, focused.arrangements, date).focusedId)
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
                    Arrangement(date, child.id, 2, "核对三条数据"),
                    future,
                ),
            ),
            today = { date },
        )

        assertEquals(TaskResult.Saved, workspace.operations.changeToday(task.reference, date, TodayAction.Defer))
        val deferred = workspace.snapshot.value
        assertEquals(listOf(task, child), TodayPlan(deferred.tasks, deferred.arrangements, date).recentGroups.single().assigned)
        assertEquals(TaskResult.Saved, workspace.operations.changeToday(task.reference, date, TodayAction.Enqueue))
        val restored = workspace.snapshot.value.arrangements
        assertEquals(listOf(other.id, task.id, child.id), restored.filter { it.date == date }.sortedBy { it.position }.map { it.taskId })
        assertEquals(listOf("整理初稿", "核对三条数据"), restored.filter { it.date == date && it.taskId != other.id }.map { it.scope })
        assertTrue(future in restored)
        assertEquals(
            TaskResult.Failed(TaskError.DateChanged),
            workspace.operations.changeToday(task.reference, date.minusDays(1), TodayAction.Defer),
        )
    }

    @Test
    fun restoringAParentKeepsAnIndependentlyDeferredBranchOutOfTheQueue() = runBlocking {
        for (schedule in listOf(null, RepeatSchedule(RepeatRule(RepeatFrequency.Daily), date))) {
            val root = Task("report", "报告", repeatSchedule = schedule)
            val held = Task("held", "等待数据", parentId = root.id)
            val nested = Task("nested", "核对原始数据", parentId = held.id)
            val active = Task("active", "整理可用材料", parentId = root.id)
            val tasks = listOf(root, held, nested, active)
            val today = tasks.mapIndexed { index, task ->
                Arrangement(date, task.id, index.toLong(), "${task.title}的原范围")
            }
            val future = Arrangement(date.plusDays(1), root.id, 0, "最终检查")
            val workspace = InMemoryWorkspace(WorkspaceSnapshot(tasks = tasks, arrangements = today + future), today = { date })

            assertEquals(TaskResult.Saved, workspace.operations.changeToday(held.reference, date, TodayAction.Defer))
            assertEquals(TaskResult.Saved, workspace.operations.changeToday(root.reference, date, TodayAction.Defer))
            assertEquals(TaskResult.Saved, workspace.operations.changeToday(root.reference, date, TodayAction.Enqueue))

            val restored = workspace.readSnapshot().arrangements.associateBy { it.date to it.taskId }
            assertEquals(listOf(held.id, nested.id), restored.values.filter { it.deferred }.sortedBy { it.position }.map { it.taskId })
            assertEquals(held.id, restored.getValue(date to nested.id).deferredByTaskId)
            assertEquals(listOf(root.id, active.id), restored.values.filter { it.date == date && !it.deferred }
                .sortedBy { it.position }.map { it.taskId })
            assertEquals(today.associate { it.taskId to it.scope }, restored.values.filter { it.date == date }.associate { it.taskId to it.scope })
            assertEquals(future, restored[future.date to future.taskId])

            assertEquals(TaskResult.Saved, workspace.operations.changeToday(held.reference, date, TodayAction.Enqueue))
            val requeued = workspace.readSnapshot().arrangements.filter { it.date == date }.sortedBy { it.position }
            assertEquals(listOf(root.id, active.id, held.id, nested.id), requeued.map { it.taskId })
            assertTrue(requeued.none { it.deferred || it.deferredByTaskId != null })
        }
    }

    @Test
    fun groupMovementAndFocusPreserveAssignedChildrenAndHideDuplicateCandidates() {
        val root = Task("report", "报告", expectedStart = date)
        val groupTask = Task("check", "核对", parentId = root.id)
        val second = Task("invoice", "发票")
        val tasks = listOf(root, groupTask, second)
        val queue = listOf(
            Arrangement(date, root.id, 0, root.title),
            Arrangement(date, groupTask.id, 1, groupTask.title),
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
    fun addingAParentKeepsItsFocusedStepGroupPinnedUntilTheParentCancelsFocus() = runBlocking {
        val other = Task("other", "先处理的工作")
        val report = Task("report", "整理报告", expectedStart = date)
        val check = Task("check", "核对数字", parentId = report.id)
        val dayQueue = listOf(
            Arrangement(date, other.id, 0, "检查收件箱"),
            Arrangement(date, check.id, 1, "核对三列数字"),
        )
        val future = Arrangement(date.plusDays(1), report.id, 0, "提交报告")
        val workspace = InMemoryWorkspace(
            WorkspaceSnapshot(tasks = listOf(other, report, check), arrangements = dayQueue + future),
            today = { date },
        )

        assertEquals(TaskResult.Saved, workspace.operations.changeToday(check.reference, date, TodayAction.Focus))
        val before = workspace.readSnapshot()
        val single = TodayPlan(before.tasks, before.arrangements, date)
        assertEquals(check.id, single.focusedId)
        assertEquals(listOf(check, other), single.pendingGroups.map { it.root })
        assertEquals(listOf(report), single.recentGroups.single().rows)

        assertEquals(TaskResult.Saved, workspace.operations.changeToday(report.reference, date, TodayAction.Enqueue))
        val grouped = workspace.readSnapshot()
        val plan = TodayPlan(grouped.tasks, grouped.arrangements, date)
        assertEquals(report.id, plan.focusedId)
        assertEquals(listOf(report, other), plan.pendingGroups.map { it.root })
        assertEquals(listOf(report, check), plan.pendingGroups.first().rows)
        assertTrue(plan.recentGroups.isEmpty())

        assertEquals(TaskResult.Saved, workspace.operations.changeToday(report.reference, date, TodayAction.Focus))
        val cleared = workspace.readSnapshot()
        assertEquals(grouped.arrangements.map { it.copy(focused = false) }.toSet(), cleared.arrangements.toSet())
        val unfocused = TodayPlan(cleared.tasks, cleared.arrangements, date)
        assertNull(unfocused.focusedId)
        assertEquals(listOf(other, report), unfocused.pendingGroups.map { it.root })
        assertEquals(dayQueue.last(), unfocused.arrangement(check))
        assertTrue(future in cleared.arrangements)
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
    fun movingAdjacentGroupsWithInterleavedStepsPreservesTheOtherGroupAndStepOrder() {
        val report = Task("report", "报告")
        val sources = Task("sources", "查资料", parentId = report.id)
        val draft = Task("draft", "写初稿", parentId = report.id)
        val invoice = Task("invoice", "报销")
        val scan = Task("scan", "扫描发票", parentId = invoice.id)
        val review = Task("review", "审阅材料")
        val tasks = listOf(report, sources, draft, invoice, scan, review)
        val queue = listOf(report, invoice, review, scan, sources, draft).mapIndexed { index, task ->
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
    fun largeWorkspaceKeepsNestedRowsInOrderAndExcludesStepsFromOtherSections() {
        val groupCount = 1_800
        val tasks = mutableListOf<Task>()
        val arrangements = mutableListOf<Arrangement>()
        repeat(groupCount) { index ->
            val root = Task("task-$index", "任务 $index", expectedStart = date)
            val branch = Task("branch-$index", "准备", parentId = root.id)
            val queued = Task("queued-$index", "核对", parentId = root.id)
            val nested = Task("nested-$index", "准备材料", parentId = branch.id)
            val deferred = Task("deferred-$index", "提交", parentId = root.id)
            tasks += listOf(root, branch, queued, nested, deferred)
            arrangements += listOf(
                Arrangement(date, root.id, index * 4L, root.title),
                Arrangement(date, queued.id, index * 4L + 1, queued.title),
                Arrangement(date, nested.id, index * 4L + 2, nested.title),
                Arrangement(date, deferred.id, index * 4L + 3, deferred.title, deferredByTaskId = deferred.id),
            )
        }

        val plan = TodayPlan(tasks, arrangements, date)
        assertEquals(groupCount, plan.pendingGroups.size)
        assertEquals(groupCount, plan.recentGroups.size)
        repeat(groupCount) { index ->
            val group = plan.pendingGroups[index]
            assertEquals(listOf("task-$index", "queued-$index", "nested-$index"), group.assigned.map(Task::id))
            assertEquals(
                listOf("task-$index", "queued-$index", "branch-$index", "nested-$index"),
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
