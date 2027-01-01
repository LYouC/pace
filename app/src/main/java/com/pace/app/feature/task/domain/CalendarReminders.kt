package com.pace.app.feature.task.domain

import java.time.LocalDateTime

/** A calendar owns the series, including future dates when pace never runs. */
internal data class CalendarReminder(
    val id: String,
    val title: String,
    val start: LocalDateTime,
    val repeat: RepeatRule? = null,
    val exclude: Set<LocalDateTime> = emptySet(),
)

internal fun WorkspaceSnapshot.calendarReminders(now: LocalDateTime): List<CalendarReminder> = buildList {
    val closed = repeatEvents.filter { it.skipped || it.completion != null }.groupBy { it.taskId }
    for (task in tasks) {
        val schedule = task.repeatSchedule
        if (schedule?.stoppedOn != null) continue
        val skipped = closed[task.id].orEmpty().mapTo(mutableSetOf()) { it.due }
        for (rule in task.reminders) {
            val after = maxOf(now, checked[rule.id] ?: now)
            if (schedule == null) {
                if (!task.done && rule.futureOnce(after)) {
                    add(CalendarReminder(rule.id, task.title, requireNotNull(rule.date).atTime(rule.time)))
                }
                continue
            }

            // An override replaces the original instance, even when its new time has passed.
            for ((date, time) in rule.overrides) {
                if (time != null && date >= schedule.since && schedule.rule.matches(date) &&
                    date !in skipped && date.atTime(time) > after) {
                    add(CalendarReminder("${rule.id}/$date", task.title, date.atTime(time)))
                }
            }
            val exceptions = skipped + rule.overrides.keys
            var first = schedule.rule.next(maxOf(schedule.since, after.toLocalDate()))
            while (first != null && (first in exceptions || first.atTime(rule.time) <= after)) {
                first = schedule.rule.next(first.plusDays(1))
            }
            val start = first ?: continue
            val exclude = exceptions.filter { it >= start && schedule.rule.matches(it) }
                .mapTo(sortedSetOf()) { it.atTime(rule.time) }
            add(CalendarReminder(rule.id, task.title, start.atTime(rule.time), schedule.rule, exclude))
        }
    }
}
