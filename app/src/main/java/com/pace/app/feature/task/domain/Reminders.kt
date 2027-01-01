package com.pace.app.feature.task.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

// A null date follows the parent schedule. A null override skips only that due day.
internal data class Reminder(
    val id: String,
    val date: LocalDate?,
    val time: LocalTime,
    val overrides: Map<LocalDate, LocalTime?> = emptyMap(),
) : java.io.Serializable {
    fun futureOnce(now: LocalDateTime) = date != null && date.atTime(time) > now
    fun timeOn(day: LocalDate) = overrides.getOrDefault(day, time)
    fun onDay(day: LocalDate, value: LocalTime?) = copy(
        overrides = if (value == time) overrides - day else (overrides + (day to value)).toSortedMap(),
    )
    fun label() = "${date ?: "每个应做日"} $time" + overrides.entries.joinToString("") {
        " · ${it.key} ${it.value ?: "取消"}"
    }
}

internal data class ReminderOccurrence(val taskId: String, val reminderId: String, val at: LocalDateTime)

internal fun reminderShift(old: Task, start: LocalDate?, end: LocalDate?): Long {
    fun delta(from: LocalDate?, to: LocalDate?) =
        if (from != null && to != null) ChronoUnit.DAYS.between(from, to) else 0L
    return delta(old.expectedStart, start).takeUnless { it == 0L } ?: delta(old.expectedEnd, end)
}

internal fun List<Reminder>.shiftBy(days: Long, now: LocalDateTime) = map {
    if (it.futureOnce(now)) it.copy(date = it.date?.plusDays(days)) else it
}

internal fun List<Reminder>.hasTimeConflict(now: LocalDateTime): Boolean {
    if (distinctBy { it.date to it.time }.size != size) return true
    return flatMap { it.overrides.keys }.distinct().any { day ->
        val times = mapNotNull { it.timeOn(day) }.filter { day.atTime(it) > now }
        times.size != times.distinct().size
    }
}

internal fun Task.withReminders(rules: List<Reminder>, now: LocalDateTime): Task {
    fun invalid(): Nothing = throw InvalidTask(TaskError.InvalidReminder)
    if (rules.isNotEmpty() && parentId != null) invalid()
    val old = reminders.associateBy { it.id }
    if (rules.hasTimeConflict(now)) invalid()
    for (item in rules) {
        if (item.id.isBlank() || item.time.second != 0 || item.time.nano != 0) invalid()
        val prior = old[item.id]
        if (item.date != null) {
            if (repeatSchedule != null || item.overrides.isNotEmpty() ||
                (item != prior && item.date.atTime(item.time) <= now)) invalid()
        } else {
            val schedule = repeatSchedule ?: invalid()
            for ((day, time) in item.overrides) {
                if (day < schedule.since || !schedule.rule.matches(day)) invalid()
                if (time != null && (time.nano != 0 || time.second != 0)) invalid()
                if (prior == null || !prior.overrides.containsKey(day) || prior.timeOn(day) != time) {
                    if (day.atTime(time ?: prior?.timeOn(day) ?: item.time) <= now) invalid()
                }
            }
        }
    }
    if (rules.map { it.id }.distinct().size != rules.size) invalid()
    return copy(reminders = rules.sortedBy { it.id })
}

internal class ReminderPlan(private val snapshot: WorkspaceSnapshot, val now: LocalDateTime) {
    private val closed = snapshot.repeatEvents.filter { it.skipped || it.completion != null }
        .mapTo(hashSetOf()) { it.taskId to it.due }

    private fun occurrences(task: Task, rule: Reminder, after: LocalDateTime) = sequence {
        val schedule = task.repeatSchedule
        if (schedule == null) {
            val at = rule.date?.atTime(rule.time) ?: return@sequence
            if (!task.done && at > after) yield(ReminderOccurrence(task.id, rule.id, at))
            return@sequence
        }
        if (schedule.stoppedOn != null) return@sequence
        var day = schedule.rule.next(maxOf(schedule.since, after.toLocalDate()))
        while (day != null) {
            val at = rule.timeOn(day)?.let(day::atTime)
            if (at != null && at > after && (task.id to day) !in closed) {
                yield(ReminderOccurrence(task.id, rule.id, at))
            }
            day = schedule.rule.next(day.plusDays(1))
        }
    }

    fun allows(item: ReminderOccurrence): Boolean {
        val task = snapshot.tasks.firstOrNull { it.id == item.taskId } ?: return false
        val rule = task.reminders.firstOrNull { it.id == item.reminderId } ?: return false
        return occurrences(task, rule, item.at.minusNanos(1)).firstOrNull() == item
    }

    fun upcoming(until: LocalDate? = null, from: LocalDate = now.toLocalDate()): List<ReminderOccurrence> = snapshot.tasks.flatMap { task ->
        task.reminders.flatMap { rule ->
            val after = if (from > now.toLocalDate()) from.atStartOfDay().minusNanos(1) else now
            val next = occurrences(task, rule, maxOf(snapshot.checked[rule.id] ?: now, after))
            if (until == null) next.take(1).toList() else next.takeWhile { it.at.toLocalDate() <= until }.toList()
        }
    }.sortedBy { it.at }

    // Advance before changing task state. Time spent completed must never become history on restore.
    fun settle(): WorkspaceSnapshot {
        val additions = snapshot.tasks.flatMap { task ->
            task.reminders.flatMap { rule ->
                val after = snapshot.checked[rule.id] ?: now
                occurrences(task, rule, after).takeWhile { it.at <= now }.toList()
            }
        }
        return snapshot.copy(history = snapshot.history + additions).markChecked(now)
    }
}

internal fun WorkspaceSnapshot.markChecked(now: LocalDateTime): WorkspaceSnapshot {
    val cursors = tasks.flatMap { it.reminders }.associate { rule ->
        rule.id to maxOf(checked[rule.id] ?: now, now)
    }
    return copy(checked = cursors)
}
