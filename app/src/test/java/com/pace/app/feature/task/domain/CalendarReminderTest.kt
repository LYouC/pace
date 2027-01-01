package com.pace.app.feature.task.domain

import com.pace.app.feature.task.reminder.firstRegistrationDue
import java.time.DayOfWeek.*
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class CalendarReminderTest {
    private val day = LocalDate.of(2026, 12, 21)
    private val now = day.atTime(8, 0)
    private val nine = LocalTime.of(9, 0)
    private val rule = Reminder("r", null, nine)
    private val task = Task("t", "测试", repeatSchedule = RepeatSchedule(
        RepeatRule(RepeatFrequency.Weekly, setOf(WEDNESDAY, MONDAY)), day
    ), reminders = listOf(rule))

    private fun project(t: Task, vararg events: RepeatEvent) =
        WorkspaceSnapshot(listOf(t), repeatEvents = events.toList()).calendarReminders(now)

    @Test fun closedDaysAndExceptionsNeverRingAtTheOriginalTime() {
        val changed = rule.onDay(day.plusDays(7), null).onDay(day.plusDays(9), nine.plusHours(2))
        val items = project(task.copy(reminders = listOf(changed)),
            RepeatEvent("t", day.plusDays(14), skipped = true),
            RepeatEvent("t", day.plusDays(16), 4, Completion(day.plusDays(16), 1)))
        val series = items.single { it.repeat != null }
        assertEquals(day.atTime(nine), series.start)
        assertEquals(setOf(7L, 9L, 14L, 16L).map { day.plusDays(it).atTime(nine) }.toSet(), series.exclude)
        assertEquals(day.plusDays(9).atTime(11, 0), items.single { it.repeat == null }.start)
        assertTrue(project(task.copy(repeatSchedule = task.repeatSchedule!!.copy(stoppedOn = day))).isEmpty())
    }

    @Test fun movingTodaysReminderEarlierOrLaterNeverCreatesTwoCopies() {
        for (time in listOf(nine.minusHours(2), nine.plusHours(1))) {
            val items = project(task.copy(reminders = listOf(rule.onDay(day, time))))
            assertEquals(day.plusDays(2).atTime(nine), items.single { it.repeat != null }.start)
            assertEquals(if (time > now.toLocalTime()) 2 else 1, items.size)
        }
    }

    @Test fun finiteScheduleAndFarFutureOneOffDoNotNeedDailyRefresh() {
        val range = RepeatRule(RepeatFrequency.DateRange, start = day, end = day.plusDays(2))
        val ranged = task.copy(repeatSchedule = RepeatSchedule(range, day))
        assertEquals(range, project(ranged).single().repeat)
        assertTrue(project(ranged, *Array(3) { RepeatEvent("t", day.plusDays(it.toLong()), skipped = true) }).isEmpty())
        val later = day.plusYears(2)
        val once = task.copy(repeatSchedule = null, reminders = listOf(rule.copy(date = later)))
        assertEquals(later.atTime(nine), project(once).single().start)
        assertTrue(project(once.copy(progress = 4)).isEmpty())
    }

    @Test fun firstSyncCrossingTheMinuteRecoversOnlyUnregisteredValidReminders() {
        val due = day.atTime(nine)
        val before = due.minusSeconds(3)
        val plan = WorkspaceSnapshot(listOf(task)).markChecked(before)
        val view = WorkspaceView(plan, day, due.plusNanos(1))
        val item = ReminderOccurrence(task.id, rule.id, due)
        assertEquals(listOf(item), view.firstRegistrationDue(before, emptySet()))
        assertTrue(view.firstRegistrationDue(before, setOf(item)).isEmpty())
        assertTrue(view.firstRegistrationDue(view.now, emptySet()).isEmpty())
        val cancelled = plan.copy(repeatEvents = listOf(RepeatEvent(task.id, day, skipped = true)))
        assertTrue(WorkspaceView(cancelled, day, due).firstRegistrationDue(before, emptySet()).isEmpty())
    }
}
