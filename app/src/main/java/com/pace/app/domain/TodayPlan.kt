package com.pace.app.domain

import java.time.LocalDate

internal data class Arrangement(
    val date: LocalDate,
    val taskId: String,
    val position: Long,
    val scope: String,
    val focused: Boolean = false,
    val deferredByTaskId: String? = null,
) {
    val deferred: Boolean get() = deferredByTaskId != null
}

internal enum class TodayAction { Enqueue, Defer, Focus, Earlier, Later }

internal data class TodayGroup(val root: Task, val assigned: List<Task>, val rows: List<Task>)

internal class TodayPlan(
    private val tasks: List<Task>,
    private val arrangements: List<Arrangement>,
    val date: LocalDate,
    private val repeatStatuses: Map<String, RepeatStatus> = emptyMap(),
    private val lastStoredPosition: Long = -1,
) {
    val tree = TaskTree(tasks)
    private val today = arrangements.filter { it.date == date }.sortedBy(Arrangement::position)
    private val entries = today.associateBy(Arrangement::taskId)
    private val active = today.filterNot(Arrangement::deferred).mapNotNull { tree[it.taskId] }
    private val pending = active.filterNot(Task::done)
    private val dated = tasks.filter { it.isExpectedOn(date) && entries[it.id] == null }
    private val deferred = today.filter(Arrangement::deferred).mapNotNull { tree[it.taskId] }
    private val recent = (dated + deferred).filterNot(Task::done)
    private val completed = (active + dated + deferred).filter(Task::done)
    private val sectionSeeds = (pending + recent + completed).mapTo(hashSetOf(), Task::id)
    private val pendingByOrder = groups(pending)

    val focusedId = today.firstOrNull { it.focused && !it.deferred }?.taskId?.let { id ->
        // An independently focused step can later join an arranged ancestor's group.
        pendingByOrder.firstOrNull { group -> group.assigned.any { it.id == id } }?.root?.id ?: id
    }
    val pendingGroups = pendingByOrder.sortedBy { it.root.id != focusedId }
    val recentGroups = groups(recent)
    val completedGroups = groups(completed)
    val outstandingPast = arrangements.filter { entry ->
        if (entry.date >= date || entry.deferred) return@filter false
        val task = tree[entry.taskId] ?: return@filter false
        !task.done && tree.root(task).repeatSchedule == null
    }.sortedWith(compareByDescending(Arrangement::date).thenBy(Arrangement::position))

    fun arrangement(task: Task): Arrangement? = entries[task.id]

    fun actions(task: Task): List<TodayAction> {
        if (task.done) return emptyList()
        if (entries[task.id]?.deferred != false) {
            return if (repeatStatuses[task.id]?.canArrange == false) emptyList() else listOf(TodayAction.Enqueue)
        }
        val group = pendingByOrder.firstOrNull { task in it.assigned } ?: return emptyList()
        return buildList {
            add(TodayAction.Defer)
            if (task == group.root) add(TodayAction.Focus)
            val peers = peersFor(task, group)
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
            TodayAction.Defer -> {
                val ids = tree.descendants(task).mapTo(hashSetOf(task.id), Task::id)
                today.map {
                    if (!it.deferred && it.taskId in ids && tree[it.taskId]?.done == false) {
                        it.copy(focused = false, deferredByTaskId = task.id)
                    } else it
                }
            }
            TodayAction.Focus -> today.map { it.copy(focused = it.taskId == task.id && focusedId != task.id) }
            TodayAction.Earlier, TodayAction.Later -> move(task, action)
        }
        return arrangements.filterNot { it.date == date } + next
    }

    private fun enqueue(task: Task): List<Arrangement> {
        val tail = maxOf(today.lastOrNull()?.position ?: -1, lastStoredPosition) + 1
        val deferredBy = entries[task.id]?.deferredByTaskId ?: return today + Arrangement(date, task.id, tail, task.title)
        val ids = tree.descendants(task).mapTo(hashSetOf(task.id), Task::id)
        val restoring = today.filter {
            it.deferredByTaskId == deferredBy && it.taskId in ids && tree[it.taskId]?.done == false
        }
        return today - restoring.toSet() + restoring.mapIndexed { i, entry ->
            entry.copy(position = tail + i, deferredByTaskId = null)
        }
    }

    private fun peersFor(task: Task, group: TodayGroup): List<Task> {
        if (task != group.root) return group.assigned.filter { it.parentId == task.parentId }
        val roots = pendingByOrder.map(TodayGroup::root)
        return if (pending.any { it.id in repeatStatuses }) roots else roots.filter { it.id != focusedId }
    }

    private fun move(task: Task, action: TodayAction): List<Arrangement> {
        val group = pendingByOrder.first { task in it.assigned }
        val peers = peersFor(task, group)
        val delta = if (action == TodayAction.Earlier) -1 else 1
        val neighbor = peers[peers.indexOf(task) + delta]
        val current = entries.getValue(task.id)
        val adjacent = entries.getValue(neighbor.id)
        // The group is ordered by its root. Steps can occupy slots between other groups.
        return today.map { entry ->
            when (entry.taskId) {
                task.id -> adjacent.copy(position = entry.position)
                neighbor.id -> current.copy(position = entry.position)
                else -> entry
            }
        }
    }

    private fun groups(seeds: List<Task>): List<TodayGroup> {
        val ids = seeds.mapTo(hashSetOf(), Task::id)
        val grouped = seeds.groupBy { task -> tree.ancestorsOf(task).lastOrNull { it.id in ids }?.id ?: task.id }
        val rank = seeds.mapIndexed { index, task -> task.id to index }.toMap()
        return grouped.entries.sortedBy { rank.getValue(it.key) }.map { (rootId, assigned) ->
            val visible = buildList {
                addAll(assigned)
                assigned.forEach { task ->
                    addAll(tree.directSteps(task).filterNot { it.id in sectionSeeds })
                }
            }
            val displayed = visible.mapTo(hashSetOf(), Task::id)
            val children = visible.filterNot { it.id == rootId }.groupBy { task ->
                tree.ancestorsOf(task).firstOrNull { it.id in displayed }?.id ?: rootId
            }
            val root = requireNotNull(tree[rootId])
            val rows = buildList {
                val pending = ArrayDeque(listOf(root))
                while (pending.isNotEmpty()) {
                    val task = pending.removeFirst()
                    add(task)
                    children[task.id].orEmpty().sortedBy { rank[it.id] ?: Int.MAX_VALUE }
                        .asReversed().forEach(pending::addFirst)
                }
            }
            TodayGroup(root, assigned, rows)
        }
    }
}

internal fun Task.isExpectedOn(date: LocalDate): Boolean {
    val start = expectedStart ?: expectedEnd ?: return false
    val end = expectedEnd ?: start
    return parentId == null && date in start..end
}
