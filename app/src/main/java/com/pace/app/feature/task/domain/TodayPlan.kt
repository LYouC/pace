package com.pace.app.feature.task.domain

import java.time.LocalDate

internal data class Arrangement(
    val date: LocalDate,
    val taskId: String,
    val position: Long,
    val scope: String,
    val focused: Boolean = false,
    val deferred: Boolean = false,
)

internal enum class TodayAction { Enqueue, Defer, Focus, Earlier, Later }

internal data class TodayGroup(val root: Task, val rows: List<Task>)

internal class TodayPlan(
    private val tasks: List<Task>,
    private val arrangements: List<Arrangement>,
    val date: LocalDate,
    private val repeatStatuses: Map<String, RepeatStatus> = emptyMap(),
    private val lastStoredPosition: Long = -1,
    ordinaryCompletions: Map<String, Completion> = emptyMap(),
) {
    val tree = TaskTree(tasks)
    private val entries = arrangements.asSequence().filter { it.date <= date }.groupBy(Arrangement::taskId)
        .mapNotNull { (id, entries) ->
            val task = tree[id] ?: return@mapNotNull null
            if (task.parentId != null) return@mapNotNull null
            val latest = entries.maxBy(Arrangement::date)
            latest.takeIf { it.date == date || (!task.done && !it.deferred && task.repeatSchedule == null) }
        }.associateBy(Arrangement::taskId)
    private val queue = entries.values.sortedWith(
        compareBy(Arrangement::position).thenBy(Arrangement::date).thenBy(Arrangement::taskId),
    )
    private val active = queue.filterNot(Arrangement::deferred).mapNotNull { tree[it.taskId] }
    private val pending = active.filterNot(Task::done)
    private val dated = tasks.filter { it.isExpectedOn(date) && entries[it.id] == null }
    private val deferred = queue.filter(Arrangement::deferred).mapNotNull { tree[it.taskId] }
    private val recent = (dated + deferred.filter(::willShowInRecent)).filterNot(Task::done)
    val focusedId = queue.firstOrNull { it.focused && !it.deferred && tree[it.taskId]?.done == false }?.taskId
    val pendingGroups = groups(pending.sortedBy { it.id != focusedId })
    val recentGroups = groups(recent)
    val completedGroups = tasks.mapNotNull { task ->
        if (task.parentId != null || !task.done) return@mapNotNull null
        val completion = repeatStatuses[task.id]?.completion ?: ordinaryCompletions[task.id]
        if (completion?.date == date) task to completion.order else null
    }.sortedByDescending { it.second }.map { (task, _) -> TodayGroup(task, listOf(task)) }
    val outstandingPast = arrangements.filter { entry ->
        if (entry.date >= date || entry.deferred) return@filter false
        val task = tree[entry.taskId] ?: return@filter false
        task.parentId == null && !task.done && task.repeatSchedule == null
    }.sortedWith(compareByDescending(Arrangement::date).thenBy(Arrangement::position))

    fun arrangement(task: Task): Arrangement? = entries[task.id]

    fun willShowInRecent(task: Task) =
        task.isExpectedOn(date) || task.repeatSchedule != null

    fun actions(task: Task): List<TodayAction> {
        if (task.parentId != null || task.done) return emptyList()
        if (entries[task.id]?.deferred != false) {
            return if (repeatStatuses[task.id]?.canArrange == false) emptyList() else listOf(TodayAction.Enqueue)
        }
        if (task !in pending) return emptyList()
        return buildList {
            add(TodayAction.Defer)
            add(TodayAction.Focus)
            val peers = reorderableTasks()
            val index = peers.indexOf(task)
            if (index > 0) add(TodayAction.Earlier)
            if (index in 0 until peers.lastIndex) add(TodayAction.Later)
        }
    }

    fun change(reference: TaskReference, action: TodayAction): List<Arrangement> {
        val task = tree[reference.id] ?: throw InvalidTask(TaskError.Missing)
        if (task.version != reference.version) throw InvalidTask(TaskError.Changed)
        if (action !in actions(task)) throw InvalidTask(TaskError.ArrangementUnavailable)
        val next = when (action) {
            TodayAction.Enqueue -> enqueue(task)
            TodayAction.Defer -> queue.map {
                if (it.taskId == task.id) it.copy(date = date, focused = false, deferred = true) else it
            }
            TodayAction.Focus -> queue.map { it.copy(focused = it.taskId == task.id && focusedId != task.id) }
            TodayAction.Earlier, TodayAction.Later -> move(task, action)
        }
        val changed = next.associateBy { it.date to it.taskId }
        return arrangements.filterNot { (it.date to it.taskId) in changed } + next
    }

    private fun enqueue(task: Task): List<Arrangement> {
        val tail = maxOf(queue.lastOrNull()?.position ?: -1, lastStoredPosition) + 1
        val old = entries[task.id]
        val entry = if (old?.deferred == true) old.copy(position = tail, deferred = false)
            else Arrangement(date, task.id, tail, task.title)
        return queue.filterNot { it.taskId == task.id } + entry
    }

    private fun reorderableTasks(): List<Task> =
        if (pending.any { it.id in repeatStatuses }) pending else pending.filter { it.id != focusedId }

    private fun move(task: Task, action: TodayAction): List<Arrangement> {
        val peers = reorderableTasks()
        val delta = if (action == TodayAction.Earlier) -1 else 1
        val neighbor = peers[peers.indexOf(task) + delta]
        // Arrangements from different dates can have the same position.
        val ordered = if (queue.distinctBy(Arrangement::position).size == queue.size) queue else {
            val start = maxOf(queue.last().position, lastStoredPosition) + 1
            queue.mapIndexed { i, entry -> entry.copy(position = start + i) }
        }
        val current = ordered.first { it.taskId == task.id }
        val adjacent = ordered.first { it.taskId == neighbor.id }
        return ordered.map { entry ->
            when (entry.taskId) {
                task.id -> adjacent.copy(position = entry.position)
                neighbor.id -> current.copy(position = entry.position)
                else -> entry
            }
        }
    }

    private fun groups(roots: List<Task>): List<TodayGroup> =
        roots.map { TodayGroup(it, listOf(it) + tree.descendants(it)) }
}

internal fun Task.isExpectedOn(date: LocalDate): Boolean {
    val start = expectedStart ?: expectedEnd ?: return false
    val end = expectedEnd ?: start
    return parentId == null && date in start..end
}
