package com.pace.app.feature.task.domain

import com.pace.app.feature.task.data.InMemoryWorkspace
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReminderTest {
    private val day = LocalDate.of(2026, 12, 17)
    private val start = day.atTime(8, 0)
    private val early = Reminder("a", day, LocalTime.of(9, 0))
    private val late = Reminder("b", day, LocalTime.of(15, 0))
    private val task = Task("t", "报告", reminders = listOf(early, late))
    private val daily = task.copy(
        repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), day),
        reminders = listOf(early.copy(date = null)),
    )

    @Test fun completionFreezesHistoryAndRestoresOnlyFuture() = runBlocking {
        var now = start
        val storage = InMemoryWorkspace(WorkspaceSnapshot(listOf(task)).markChecked(start))
        val workspace = Workspace(storage, { day }) { now }
        now = day.atTime(10, 0)
        workspace.setTaskCompleted(task.reference, true)
        assertEquals(listOf("a"), storage.readSnapshot().history.map { it.reminderId })
        assertTrue(workspace.read(day).reminders.upcoming().isEmpty())
        suspend fun change(done: Boolean) {
            workspace.setTaskCompleted(storage.readSnapshot().tasks.single().reference, done)
        }
        change(false)
        assertEquals("b", workspace.read(day).reminders.upcoming().single().reminderId)
        change(true)
        now = day.atTime(16, 0)
        change(false)
        workspace.settleReminders()
        assertEquals(listOf("a"), workspace.read(day).reminderHistory.map { it.reminderId })
        assertTrue(workspace.read(day).reminders.upcoming().isEmpty())
    }

    @Test fun exceptionsAndClosedRoundsAffectOnlyOneDay() {
        val rule = daily.reminders.single().onDay(day, null).onDay(day.plusDays(1), late.time)
        val before = WorkspaceSnapshot(listOf(daily.withReminders(listOf(rule), start))).markChecked(start)
        val plan = ReminderPlan(before, start)
        assertEquals(day.plusDays(1).atTime(late.time), plan.upcoming().single().at)
        assertEquals(2, plan.upcoming(day.plusDays(2)).size)
        for (event in listOf(RepeatEvent("t", day.plusDays(1), skipped = true),
            RepeatEvent("t", day.plusDays(1), 4, Completion(day.plusDays(1), 1)))) {
            val changed = before.copy(repeatEvents = listOf(event))
            assertEquals(day.plusDays(2), ReminderPlan(changed, start).upcoming().single().at.toLocalDate())
            assertFalse(ReminderPlan(changed, start).allows(plan.upcoming().single()))
        }
        val ended = ReminderPlan(before, start.plusDays(3)).settle()
        assertEquals(2, ended.history.size)
        assertEquals(ended, ReminderPlan(ended, start.plusDays(3)).settle())
    }

    @Test fun rejectStepPastDuplicateAndWrongType() {
        for (invalid in listOf(listOf(early, early.copy(id = "c")), listOf(early.copy(time = LocalTime.MIDNIGHT)),
            listOf(early.copy(date = null)))) {
            assertThrows(InvalidTask::class.java) { task.withReminders(invalid, start) }
        }
        assertThrows(InvalidTask::class.java) { task.copy(parentId = "x").withReminders(listOf(early), start) }
    }

    @Test fun expiredExceptionsNeverBlockFutureRulesAndChangedTimeCanBeCancelled() {
        val changed = daily.reminders.single().onDay(day, late.time)
        val current = daily.copy(reminders = listOf(changed))
        val cancelled = current.withReminders(listOf(changed.onDay(day, null)), day.atTime(10, 0))
        assertNull(cancelled.reminders.single().timeOn(day))
        val tomorrow = start.plusDays(1)
        assertEquals(2, current.withReminders(listOf(changed, late.copy(date = null)), tomorrow).reminders.size)
        assertThrows(InvalidTask::class.java) { current.withReminders(listOf(changed, late.copy(date = null)), start) }
    }

    @Test fun shiftsOnlyFutureAndStopsSchedule() {
        val at = day.atTime(12, 0)
        assertEquals(listOf(day, day.plusDays(2)), task.reminders.shiftBy(2, at).map { it.date })
        val stopped = daily.copy(repeatSchedule = daily.repeatSchedule!!.copy(stoppedOn = day))
        assertTrue(ReminderPlan(WorkspaceSnapshot(listOf(stopped)), start).upcoming().isEmpty())
    }
}
