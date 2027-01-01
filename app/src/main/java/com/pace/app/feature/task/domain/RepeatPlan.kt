package com.pace.app.feature.task.domain

import java.time.DayOfWeek
import java.time.LocalDate

internal enum class RepeatFrequency { Daily, Weekly, DateRange }

internal data class RepeatRule(
    val frequency: RepeatFrequency,
    val weekdays: Set<DayOfWeek> = emptySet(),
    val start: LocalDate? = null,
    val end: LocalDate? = null,
) {
    fun validate() {
        when (frequency) {
            RepeatFrequency.Daily -> Unit
            RepeatFrequency.Weekly -> if (weekdays.isEmpty()) throw InvalidTask(TaskError.RepeatWeekdaysRequired) else Unit
            RepeatFrequency.DateRange -> {
                if (start == null || end == null || end < start) throw InvalidTask(TaskError.InvalidDates)
            }
        }
    }

    fun matches(date: LocalDate): Boolean = when (frequency) {
        RepeatFrequency.Daily -> true
        RepeatFrequency.Weekly -> date.dayOfWeek in weekdays
        RepeatFrequency.DateRange -> start != null && end != null && date in start..end
    }

    fun latest(onOrBefore: LocalDate, since: LocalDate): LocalDate? {
        val date = when (frequency) {
            RepeatFrequency.Daily -> onOrBefore
            RepeatFrequency.Weekly -> (0L..6L).firstNotNullOfOrNull {
                onOrBefore.minusDays(it).takeIf(::matches)
            }
            RepeatFrequency.DateRange -> end?.let { minOf(it, onOrBefore) }?.takeIf(::matches)
        }
        return date?.takeIf { it >= since }
    }

    fun next(onOrAfter: LocalDate): LocalDate? = when (frequency) {
        RepeatFrequency.Daily -> onOrAfter
        RepeatFrequency.Weekly -> (0L..6L).firstNotNullOfOrNull {
            onOrAfter.plusDays(it).takeIf(::matches)
        }
        RepeatFrequency.DateRange -> start?.let { maxOf(it, onOrAfter) }?.takeIf(::matches)
    }
}

internal data class RepeatSchedule(
    val rule: RepeatRule,
    val since: LocalDate,
    val previousDue: LocalDate? = null,
    val stoppedOn: LocalDate? = null,
) {
    fun activeDue(today: LocalDate): LocalDate? =
        rule.latest(today, since) ?: previousDue?.takeIf { it <= today && rule.matches(it) }

    fun change(rule: RepeatRule, today: LocalDate): RepeatSchedule {
        if (this.rule == rule) return this
        val previous = activeDue(today)?.takeIf { it < today && rule.matches(it) }
        return RepeatSchedule(rule, today, previous, stoppedOn)
    }
}

internal data class RepeatEvent(
    val taskId: String,
    val due: LocalDate,
    val progress: Int = 0,
    val completion: Completion? = null,
    val skipped: Boolean = false,
) {
    val completedOn get() = completion?.date
}

internal data class RepeatStatus(
    val rootId: String,
    val due: LocalDate?,
    val nextDue: LocalDate?,
    val stopped: Boolean,
    val ended: Boolean,
    val skipped: Boolean,
    val directlySkipped: Boolean,
    val canAct: Boolean,
    val canArrange: Boolean,
    val progress: Int,
    val completion: Completion?,
)

internal enum class RepeatAction { Skip, UndoSkip, Stop, Resume }

internal data class RepeatSkipChanges(
    val events: List<RepeatEvent>,
    val applied: List<TaskReference>,
    val errors: List<TaskError>,
)

internal class RepeatPlan(
    private val tasks: List<Task>,
    private val events: List<RepeatEvent>,
    private val arrangements: List<Arrangement>,
    val today: LocalDate,
) {
    private val tree = TaskTree(tasks)
    private val eventsByKey = events.associateBy { it.taskId to it.due }
    private val arrangementByTask = arrangements.filter { it.date == today }.associateBy(Arrangement::taskId)

    fun status(task: Task): RepeatStatus? = status(task, eventsByKey)

    private fun status(task: Task, roundEvents: Map<Pair<String, LocalDate>, RepeatEvent>): RepeatStatus? {
        val root = tree[tree.root(task).id] ?: return null
        val schedule = root.repeatSchedule ?: return null
        val stopped = schedule.stoppedOn != null
        val due = if (schedule.stoppedOn != null) {
            schedule.stoppedOn.takeIf { it == today && roundEvents[root.id to today]?.completedOn != null }
        } else schedule.activeDue(today)
        val ownEvent = due?.let { roundEvents[task.id to it] }
        val rootEvent = due?.let { roundEvents[root.id to it] }
        val ancestorCompleted = due != null && tree.ancestorsOf(task).any { roundEvents[it.id to due]?.progress == 4 }
        val progress = if (ancestorCompleted) 4 else ownEvent?.progress ?: 0
        val skipped = rootEvent?.skipped == true
        val deferred = due == today && arrangementByTask[root.id]?.deferred == true
        val open = !stopped && !skipped
        val nextDue = if (stopped) null else {
            val after = if (due == today) today.plusDays(1) else today
            schedule.rule.next(maxOf(schedule.since, after))
        }
        return RepeatStatus(
            rootId = root.id,
            due = due,
            nextDue = nextDue,
            stopped = stopped,
            ended = !stopped && nextDue == null && (due == null || rootEvent?.progress == 4 || rootEvent?.skipped == true),
            skipped = skipped,
            directlySkipped = skipped && due == today && root.id == task.id,
            canAct = open && due != null && !deferred && !ancestorCompleted,
            canArrange = root.id == task.id && open && due == today && progress != 4,
            progress = progress,
            completion = ownEvent?.completion,
        )
    }

    fun completed(taskId: String): List<RepeatEvent> = events.filter { it.taskId == taskId && it.completedOn != null }
        .sortedByDescending(RepeatEvent::due)

    fun displayTask(task: Task): Task = status(task)?.let { task.copy(progress = it.progress) } ?: task

    fun displayedArrangements(): List<Arrangement> {
        val active = arrangements.filter { arrangement ->
            val task = tree[arrangement.taskId] ?: return@filter false
            if (task.parentId != null) return@filter false
            val status = status(task) ?: return@filter true
            arrangement.date == today && status.due == today && !status.skipped && (!status.stopped || status.progress == 4)
        }
        val tail = (arrangementByTask.values.maxOfOrNull(Arrangement::position) ?: -1) + 1
        val implicit = tasks.asSequence().filter { it.repeatSchedule != null && it.id !in arrangementByTask }
            .filter { task ->
                val status = status(task)
                status?.due == today && !status.skipped && (!status.stopped || status.progress == 4)
            }.mapIndexed { index, task -> Arrangement(today, task.id, tail + index, task.title) }.toList()
        return active + implicit
    }

    fun setProgress(
        reference: TaskReference, expectedDue: LocalDate, progress: Int, completion: Boolean,
        nextCompletion: (LocalDate) -> Completion,
    ): List<RepeatEvent> {
        val task = checked(reference)
        val status = status(task) ?: throw InvalidTask(TaskError.RepeatUnavailable)
        if (status.due != expectedDue) throw InvalidTask(TaskError.RepeatUnavailable)
        if (tree.ancestorsOf(task).any { eventsByKey[it.id to expectedDue]?.progress == 4 }) {
            throw InvalidTask(TaskError.ParentCompleted)
        }
        if (!status.canAct) throw InvalidTask(TaskError.RepeatUnavailable)
        if (progress !in 0..4 || !completion && tree.hasSteps(task)) throw InvalidTask(TaskError.InvalidProgress)
        val existing = eventsByKey[task.id to expectedDue]
        if ((existing?.progress ?: 0) == progress) return events
        val changed = (existing ?: RepeatEvent(task.id, expectedDue)).copy(
            progress = progress,
            completion = if (progress == 4 && status.rootId == task.id) nextCompletion(today) else null,
        )
        if (existing?.progress != 4 || progress == 4) return replace(changed)
        val descendants = tree.descendants(task).mapTo(hashSetOf(), Task::id)
        return replace(changed).map {
            if (it.due == expectedDue && it.taskId in descendants) it.copy(progress = 0, completion = null)
            else it
        }
    }

    fun setSkipped(reference: TaskReference, date: LocalDate, skipped: Boolean): List<RepeatEvent> =
        skipChange(reference, date, skipped, eventsByKey)?.let(::replace) ?: events

    fun setSkippedTogether(references: List<TaskReference>, skipped: Boolean): RepeatSkipChanges {
        val roundEvents = eventsByKey.toMutableMap()
        val changed = linkedMapOf<Pair<String, LocalDate>, RepeatEvent>()
        val applied = mutableListOf<TaskReference>()
        val errors = mutableListOf<TaskError>()
        for (reference in references) {
            try {
                skipChange(reference, today, skipped, roundEvents)?.let { event ->
                    val key = event.taskId to event.due
                    roundEvents[key] = event
                    changed[key] = event
                }
                applied.add(reference)
            } catch (failure: InvalidTask) {
                errors.add(failure.error)
            }
        }
        val next = if (changed.isEmpty()) events else events.filterNot { (it.taskId to it.due) in changed } + changed.values
        return RepeatSkipChanges(next, applied, errors)
    }

    private fun skipChange(
        reference: TaskReference, date: LocalDate, skipped: Boolean, roundEvents: Map<Pair<String, LocalDate>, RepeatEvent>,
    ): RepeatEvent? {
        val task = checked(reference)
        if (date != today) throw InvalidTask(TaskError.DateChanged)
        if (task.parentId != null) throw InvalidTask(TaskError.RepeatUnavailable)
        val state = status(task, roundEvents) ?: throw InvalidTask(TaskError.RepeatUnavailable)
        if (state.due != today || state.stopped || state.progress == 4) throw InvalidTask(TaskError.RepeatUnavailable)
        val existing = roundEvents[task.id to today]
        if (skipped && !state.canAct) throw InvalidTask(TaskError.RepeatUnavailable)
        if ((existing?.skipped == true) == skipped) return null
        return (existing ?: RepeatEvent(task.id, today)).copy(skipped = skipped)
    }

    fun setStopped(reference: TaskReference, stopped: Boolean): List<Task> {
        val task = checked(reference)
        val schedule = task.repeatSchedule ?: throw InvalidTask(TaskError.RepeatUnavailable)
        if ((schedule.stoppedOn != null) == stopped) return tasks
        val changed = if (stopped) schedule.copy(stoppedOn = today) else schedule.copy(since = today, previousDue = null, stoppedOn = null)
        return tasks.map {
            if (it.id == task.id) it.copy(repeatSchedule = changed, version = it.version + 1) else it
        }
    }

    private fun checked(reference: TaskReference): Task {
        val task = tree[reference.id] ?: throw InvalidTask(TaskError.Missing)
        if (task.version != reference.version) throw InvalidTask(TaskError.Changed)
        return task
    }

    private fun replace(event: RepeatEvent): List<RepeatEvent> =
        events.filterNot { it.taskId == event.taskId && it.due == event.due } + event
}
