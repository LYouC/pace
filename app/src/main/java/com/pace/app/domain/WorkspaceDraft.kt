package com.pace.app.domain

import java.time.LocalDate

internal class WorkspaceDraft(private val snapshot: WorkspaceSnapshot) {
    private val tree = TaskTree(snapshot.tasks)
    fun task(id: String): Task? = tree[id]
    fun root(task: Task): Task = tree.root(task)
    fun hasSteps(task: Task): Boolean = tree.hasSteps(task)
    fun descendants(task: Task): List<Task> = tree.descendants(task)

    fun edit(edit: TaskEdit, date: LocalDate, descriptions: Map<String, String> = emptyMap()): WorkspaceDraft {
        val changed = snapshot.edit(edit, date)
        if (descriptions.isEmpty()) return WorkspaceDraft(changed)
        return WorkspaceDraft(changed.copy(tasks = changed.tasks.map { task ->
            descriptions[task.id]?.let { task.copy(description = it) } ?: task
        }))
    }

    fun delete(task: TaskReference, date: LocalDate) = WorkspaceDraft(snapshot.delete(task, date))
    fun updateProgress(task: TaskReference, progress: Int, due: LocalDate?, date: LocalDate, completion: Boolean) =
        WorkspaceDraft(snapshot.updateProgress(task, progress, due, date, completion))

    fun changeRepeat(task: TaskReference, date: LocalDate, today: LocalDate, action: RepeatAction) =
        WorkspaceDraft(snapshot.changeRepeat(task, date, today, action))

    fun enqueue(task: TaskReference, date: LocalDate, scope: String?): WorkspaceDraft {
        val enqueued = snapshot.changeToday(task, date, date, TodayAction.Enqueue)
        if (scope.isNullOrBlank()) return WorkspaceDraft(enqueued)
        return WorkspaceDraft(enqueued.copy(arrangements = enqueued.arrangements.map {
            if (it.taskId == task.id && it.date == date) it.copy(scope = scope) else it
        }))
    }

    fun place(
        fromId: String, fromDate: LocalDate?, toId: String, toDate: LocalDate?, scope: String?,
    ): WorkspaceDraft {
        val source = fromDate?.let { date ->
            snapshot.arrangements.firstOrNull { it.taskId == fromId && it.date == date }
                ?: throw InvalidTask(TaskError.ArrangementSourceMissing)
        }
        if (toDate == null) {
            if (source == null) throw InvalidTask(TaskError.ArrangementUnavailable)
            return WorkspaceDraft(snapshot.copy(arrangements = snapshot.arrangements - source))
        }
        val target = snapshot.tasks.firstOrNull { it.id == toId } ?: throw InvalidTask(TaskError.Missing)
        val tree = TaskTree(snapshot.tasks)
        if (target.done || tree.root(target).repeatSchedule != null) {
            throw InvalidTask(TaskError.ArrangementUnavailable)
        }
        val existing = snapshot.arrangements.firstOrNull { it.taskId == target.id && it.date == toDate }
        val restoring = source == null && existing?.deferred == true
        if (existing != null && existing != source && !restoring) throw InvalidTask(TaskError.ArrangementUnavailable)
        val text = scope?.takeIf { it.isNotBlank() } ?: source?.scope ?: existing?.scope ?: target.title
        if (source != null && fromId == toId && fromDate == toDate) {
            if (source.scope == text) return this
            return WorkspaceDraft(snapshot.copy(arrangements = snapshot.arrangements.map {
                if (it == source) source.copy(scope = text) else it
            }))
        }
        val position = source?.position?.takeIf { fromDate == toDate }
            ?: ((snapshot.arrangements.filter { it.date == toDate }.maxOfOrNull(Arrangement::position) ?: -1) + 1)
        val entry = Arrangement(toDate, toId, position, text, focused = fromDate == toDate && source?.focused == true)
        return WorkspaceDraft(snapshot.copy(arrangements = snapshot.arrangements.filterNot { it == source || it == existing } + entry))
    }

    internal fun result(): WorkspaceSnapshot = snapshot
}
