package com.pace.app

import com.pace.app.data.InMemoryWorkspace
import com.pace.app.domain.Importance
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import com.pace.app.ui.TaskDetailFields
import com.pace.app.ui.TaskScheduleDraft
import com.pace.app.ui.mergeTaskDetail
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskDetailDraftTest {
    @Test fun convertingToRepeatCannotSilentlyDropConcurrentReminder() {
        val base = TaskDetailFields(name = "报告")
        val draft = base.copy(schedule = TaskScheduleDraft(RepeatFrequency.Daily))
        val saved = base.copy(reminders = listOf(com.pace.app.domain.Reminder("a", LocalDate.of(2026, 12, 19), java.time.LocalTime.NOON)))
        val merge = mergeTaskDetail(base, draft, saved)
        assertTrue(merge.conflicts.single().name.contains("提醒"))
        assertEquals(saved, merge.useSaved)
        assertEquals(draft, merge.keepDraft)
    }

    @Test fun remindersMergeWithTitleAndExposeConflictingTimes() {
        val base = TaskDetailFields(name = "报告")
        val rule = com.pace.app.domain.Reminder("r", null, java.time.LocalTime.NOON)
        val draft = base.copy(reminders = listOf(rule))
        val rename = base.copy(name = "总结")
        assertEquals(draft.copy(name = "总结"), mergeTaskDetail(base, draft, rename).keepDraft)
        val conflict = mergeTaskDetail(base, draft, base.copy(reminders = listOf(rule.copy(time = rule.time.plusHours(1)))))
        assertEquals("提醒", conflict.conflicts.single().name)
        assertEquals(draft, conflict.keepDraft)
    }

    @Test
    fun disjointChangesKeepTheDraftAndLatestFields() {
        val original = TaskDetailFields(name = "报告", description = "旧进展")
        val draft = original.copy(description = "保留的草稿", showProgress = true)
        val saved = original.copy(name = "项目复盘", importance = Importance.High, progress = 2)

        val merge = mergeTaskDetail(original, draft, saved)

        assertTrue(merge.conflicts.isEmpty())
        assertEquals(saved.copy(description = draft.description, showProgress = true), merge.keepDraft)
        assertEquals(merge.keepDraft, merge.useSaved)
    }

    @Test
    fun choosingConflictValuesOnlyChangesTheFieldsBothSidesEdited() {
        val original = TaskDetailFields(name = "报告", description = "旧进展",
            schedule = TaskScheduleDraft(start = "2026-12-01", end = "2026-12-03"))
        val draft = original.copy(name = "报告草稿", description = "待保存的进展",
            schedule = TaskScheduleDraft(start = "2026-12-02", end = "2026-12-03"))
        val saved = original.copy(name = "已更正名称", weight = 35,
            schedule = TaskScheduleDraft(RepeatFrequency.Daily))

        val merge = mergeTaskDetail(original, draft, saved)

        assertEquals(listOf("名称", "日期和重复规则"), merge.conflicts.map { it.name })
        assertEquals(draft.copy(weight = 35), merge.keepDraft)
        assertEquals(saved.copy(description = draft.description), merge.useSaved)
    }

    @Test
    fun theSameEditOnBothSidesDoesNotNeedConfirmation() {
        val original = TaskDetailFields(name = "报告", description = "旧说明")
        val edited = original.copy(description = "")
        val merge = mergeTaskDetail(original, edited, edited)

        assertTrue(merge.conflicts.isEmpty())
        assertEquals(edited, merge.keepDraft)
    }

    @Test
    fun repeatProgressDraftChecksForInterveningChangesBeforeSaving() = runBlocking {
        val firstDay = LocalDate.of(2026, 12, 4)
        var today = firstDay
        val workspace = InMemoryWorkspace(today = { today })
        val original = TaskEdit(
            null, "读书", "旧说明", null, null, null, emptyList(),
            newTaskId = "reading", repeatRule = RepeatRule(RepeatFrequency.Daily), showProgress = true,
        )
        assertEquals(TaskResult.Saved, workspace.operations.editTask(original))
        val task = workspace.readSnapshot().tasks.single()
        val draft = original.copy(task = task.reference, description = "新说明草稿", progress = 2,
            repeatDue = firstDay, expectedRepeatProgress = 0)

        assertEquals(TaskResult.Saved, workspace.operations.setProgress(task.reference, 3, firstDay))
        val afterOtherWrite = workspace.readSnapshot()
        assertEquals(TaskResult.Failed(TaskError.Changed), workspace.operations.editTask(draft))
        assertEquals(afterOtherWrite, workspace.readSnapshot())

        today = firstDay.plusDays(1)
        assertEquals(TaskResult.Failed(TaskError.Changed), workspace.operations.editTask(draft))
        assertEquals(afterOtherWrite, workspace.readSnapshot())

        assertEquals(TaskResult.Saved, workspace.operations.editTask(draft.copy(progress = null)))
        val saved = workspace.readSnapshot()
        assertEquals("新说明草稿", saved.tasks.single().description)
        assertEquals(afterOtherWrite.repeatEvents, saved.repeatEvents)

        val reviewed = draft.copy(task = saved.tasks.single().reference, repeatDue = today)
        assertEquals(TaskResult.Saved, workspace.operations.editTask(reviewed))
        val events = workspace.readSnapshot().repeatEvents.associate { it.due to it.progress }
        assertEquals(mapOf(firstDay to 3, today to 2), events)
    }
}
