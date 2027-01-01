package com.pace.app.feature.task.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

internal const val MaxTaskTitleLength = 200

internal enum class Importance { Critical, High, Normal, Optional }

internal data class Task(
    val id: String,
    val title: String,
    val parentId: String? = null,
    val description: String = "",
    val importance: Importance? = null,
    val expectedStart: LocalDate? = null,
    val expectedEnd: LocalDate? = null,
    val progress: Int = 0,
    val version: Long = 0,
    val showProgress: Boolean = false,
    val weight: Int? = null,
    val repeatSchedule: RepeatSchedule? = null,
    val reminders: List<Reminder> = emptyList(),
) {
    val done: Boolean get() = progress == 4
    val reference: TaskReference get() = TaskReference(id, version)

    fun canMoveToToday(today: LocalDate): Boolean =
        parentId == null && repeatSchedule == null && expectedStart != null && expectedStart != today
}

internal data class TaskReference(val id: String, val version: Long)

internal data class TaskDeletionRequest(val task: TaskReference, val descendants: List<TaskReference>)

internal data class TaskEdit(
    val task: TaskReference?,
    val title: String,
    val description: String,
    val importance: Importance?,
    val expectedStart: LocalDate?,
    val expectedEnd: LocalDate?,
    val steps: List<String>,
    val newTaskId: String = UUID.randomUUID().toString(),
    val showProgress: Boolean = false,
    val progress: Int? = null,
    val weight: Int? = null,
    val repeatRule: RepeatRule? = null,
    val repeatDue: LocalDate? = null,
    val stepIds: List<String>? = null,
    val expectedRepeatProgress: Int? = null,
    val reminders: List<Reminder>? = null,
    val enqueueOnCreate: Boolean = false,
)

internal enum class TaskError {
    Missing, Changed, TitleRequired, TitleTooLong, InvalidDates, ParentCompleted, TooManySteps, StepNestingUnavailable,
    DateChanged, ArrangementUnavailable, ArrangementSourceMissing, InvalidProgress, InvalidWeight, RepeatWeekdaysRequired,
    RepeatUnavailable, InvalidReminder, Storage
}

internal sealed interface TaskResult {
    data object Saved : TaskResult
    data class Failed(val error: TaskError) : TaskResult
}

internal class InvalidTask(val error: TaskError) : IllegalArgumentException(error.name)

internal class TaskTree(private val tasks: List<Task>) {
    private val byId = tasks.associateBy(Task::id)
    private val children = tasks.groupBy(Task::parentId)

    operator fun get(id: String): Task? = byId[id]

    fun directSteps(task: Task): List<Task> = children[task.id].orEmpty()

    fun root(task: Task): Task = ancestors(task).lastOrNull() ?: task

    fun hasCompletedAncestor(task: Task): Boolean = ancestors(task).any(Task::done)

    fun orderedTasks(): List<Task> = branch(null)

    fun edit(edit: TaskEdit, date: LocalDate): List<Task> {
        if (edit.task == null && edit.newTaskId in byId) return tasks
        val existing = edit.task?.let(::checked)
        val title = edit.title.trim()
        val steps = edit.steps.map(String::trim).filter(String::isNotEmpty)
        val stepIds = edit.stepIds
        if (stepIds != null && (stepIds.size != steps.size || stepIds.toSet().size != stepIds.size ||
                    stepIds.any { it in byId || it == edit.newTaskId })) {
            throw InvalidTask(TaskError.Changed)
        }
        if (title.isEmpty()) throw InvalidTask(TaskError.TitleRequired)
        if (title.length > MaxTaskTitleLength || steps.any { it.length > MaxTaskTitleLength }) throw InvalidTask(TaskError.TitleTooLong)
        if (edit.expectedStart != null && edit.expectedEnd != null && edit.expectedEnd < edit.expectedStart) {
            throw InvalidTask(TaskError.InvalidDates)
        }
        val task = existing ?: Task(edit.newTaskId, title)
        if (task.parentId != null && steps.isNotEmpty()) throw InvalidTask(TaskError.StepNestingUnavailable)
        if (task.parentId != null && edit.repeatRule != null) throw InvalidTask(TaskError.RepeatUnavailable)
        edit.repeatRule?.validate()
        val schedule = edit.repeatRule?.let { task.repeatSchedule?.change(it, date) ?: RepeatSchedule(it, date) }
        val directSteps = children[task.id].orEmpty()
        if (directSteps.size + steps.size > 99) throw InvalidTask(TaskError.TooManySteps)
        if (edit.weight != null && edit.weight !in 1..99) throw InvalidTask(TaskError.InvalidWeight)
        if (task.parentId != null) {
            val weights = children[task.parentId].orEmpty().map { if (it.id == task.id) edit.weight else it.weight }
            validateWeights(weights)
        }
        validateWeights(directSteps.map(Task::weight) + List(steps.size) { null })
        val progress = if (edit.progress != null) {
            if (hasCompletedAncestor(task)) throw InvalidTask(TaskError.ParentCompleted)
            if (edit.progress !in 0..4 || directSteps.isNotEmpty() || steps.isNotEmpty()) throw InvalidTask(TaskError.InvalidProgress)
            edit.progress
        } else if (!task.done && directSteps.isEmpty() && steps.isNotEmpty()) {
            0
        } else {
            task.progress
        }
        val saved = task.copy(
            title = title,
            description = edit.description,
            importance = edit.importance,
            expectedStart = edit.expectedStart.takeIf { task.parentId == null && schedule == null },
            expectedEnd = edit.expectedEnd.takeIf { task.parentId == null && schedule == null },
            version = task.version + 1,
            progress = if (schedule != null) 0 else progress,
            showProgress = edit.showProgress,
            weight = edit.weight.takeIf { task.parentId != null },
            repeatSchedule = schedule,
            reminders = when {
                (task.repeatSchedule == null) != (schedule == null) -> emptyList()
                schedule == null -> task.reminders
                else -> task.reminders.map { rule ->
                    rule.copy(overrides = rule.overrides.filterKeys { it >= schedule.since && schedule.rule.matches(it) })
                }
            },
        )
        val added = steps.mapIndexed { index, name ->
            Task(stepIds?.get(index) ?: UUID.randomUUID().toString(), name, parentId = saved.id, progress = if (saved.done) 4 else 0)
        }
        val typeChanged = (existing?.repeatSchedule == null) != (schedule == null)
        val reset = if (typeChanged) branch(saved.id).mapTo(hashSetOf(), Task::id) else emptySet()
        val updated = if (existing == null) tasks + saved else tasks.map {
            when {
                it.id == saved.id -> saved
                it.id in reset && it.progress != 0 -> it.copy(progress = 0, version = it.version + 1)
                else -> it
            }
        }
        return updated + added
    }

    fun moveToToday(reference: TaskReference, today: LocalDate): List<Task> {
        val task = checked(reference)
        if (!task.canMoveToToday(today)) throw InvalidTask(TaskError.ArrangementUnavailable)
        val shift = ChronoUnit.DAYS.between(task.expectedStart, today)
        val moved = task.copy(
            expectedStart = today,
            expectedEnd = task.expectedEnd?.plusDays(shift),
            version = task.version + 1,
        )
        return tasks.map { if (it.id == task.id) moved else it }
    }

    fun setCompleted(reference: TaskReference, done: Boolean): List<Task> {
        val task = checked(reference)
        if (hasCompletedAncestor(task)) throw InvalidTask(TaskError.ParentCompleted)
        if (task.done == done) return tasks
        val affected = branch(task.id).mapTo(mutableSetOf(task.id), Task::id)
        val progress = if (done) 4 else 0
        return tasks.map {
            if (it.id in affected && it.progress != progress) it.copy(progress = progress, version = it.version + 1) else it
        }
    }

    fun deletionRequest(reference: TaskReference): TaskDeletionRequest = TaskDeletionRequest(
        reference, byId[reference.id]?.let { descendants(it).map(Task::reference) }.orEmpty(),
    )

    fun delete(reference: TaskReference, expectedDescendants: List<TaskReference>? = null): List<Task> {
        val task = checked(reference)
        val descendants = branch(task.id)
        if (expectedDescendants != null && descendants.map(Task::reference) != expectedDescendants) {
            throw InvalidTask(TaskError.Changed)
        }
        val removed = descendants.mapTo(mutableSetOf(task.id), Task::id)
        return tasks.filterNot { it.id in removed }.map {
            if (it.id == task.parentId) {
                val progress = if (!it.done && children[it.id].orEmpty().size == 1) 0 else it.progress
                it.copy(version = it.version + 1, progress = progress)
            } else it
        }
    }

    fun setProgress(reference: TaskReference, progress: Int): List<Task> {
        val task = checked(reference)
        if (hasCompletedAncestor(task)) throw InvalidTask(TaskError.ParentCompleted)
        if (progress !in 0..4 || !children[task.id].isNullOrEmpty()) throw InvalidTask(TaskError.InvalidProgress)
        return tasks.map {
            if (it.id == task.id && it.progress != progress) it.copy(progress = progress, version = it.version + 1) else it
        }
    }

    fun percent(task: Task): Int {
        if (task.done) return 100
        val direct = children[task.id].orEmpty()
        if (direct.isEmpty()) return task.progress * 25
        val average = averageWeight(direct.map(Task::weight))
        return direct.filter(Task::done).sumOf { it.weight ?: average }
    }

    fun automaticWeight(task: Task): Int? = task.parentId?.let { parent ->
        averageWeight(children[parent].orEmpty().map { if (it.id == task.id) null else it.weight })
    }

    fun hasSteps(task: Task): Boolean = !children[task.id].isNullOrEmpty()

    fun independentSelections(ids: Set<String>): List<TaskReference> = tasks
        .filter { it.id in ids && ancestors(it).none { parent -> parent.id in ids } }
        .map(Task::reference)

    fun descendants(task: Task): List<Task> = branch(task.id)
    fun ancestorsOf(task: Task): Sequence<Task> = ancestors(task)

    private fun checked(reference: TaskReference): Task {
        val task = byId[reference.id] ?: throw InvalidTask(TaskError.Missing)
        if (task.version != reference.version) throw InvalidTask(TaskError.Changed)
        return task
    }

    private fun ancestors(task: Task): Sequence<Task> = generateSequence(task.parentId?.let(byId::get)) {
        it.parentId?.let(byId::get)
    }

    private fun validateWeights(weights: List<Int?>) {
        if (weights.sumOf { it ?: 1 } > 99) throw InvalidTask(TaskError.InvalidWeight)
    }

    private fun averageWeight(weights: List<Int?>): Int {
        val automatic = weights.count { it == null }
        return if (automatic == 0) 0 else (99 - weights.sumOf { it ?: 0 }) / automatic
    }

    private fun branch(parentId: String?): List<Task> = buildList {
        val pending = ArrayDeque(children[parentId].orEmpty())
        while (pending.isNotEmpty()) {
            val next = pending.removeFirst()
            add(next)
            children[next.id].orEmpty().asReversed().forEach(pending::addFirst)
        }
    }
}
