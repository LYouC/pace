package com.pace.app.feature.task.domain

import java.time.LocalDate

internal class WorkspaceDraft(private val snapshot: WorkspaceSnapshot, val now: java.time.LocalDateTime = java.time.LocalDateTime.MIN) {
    private fun next(value: WorkspaceSnapshot) = WorkspaceDraft(value, now)

    private val tree = TaskTree(snapshot.tasks)
    fun task(id: String): Task? = tree[id]
    fun root(task: Task): Task = tree.root(task)
    fun hasSteps(task: Task): Boolean = tree.hasSteps(task)

    fun edit(edit: TaskEdit, date: LocalDate, descriptions: Map<String, String> = emptyMap()): WorkspaceDraft {
        val changed = snapshot.edit(edit, date, now)
        if (descriptions.isEmpty()) return next(changed)
        return next(changed.copy(tasks = changed.tasks.map { task ->
            descriptions[task.id]?.let { task.copy(description = it) } ?: task
        }))
    }

    fun delete(task: TaskReference, date: LocalDate) = next(snapshot.delete(task, date))
    fun updateProgress(task: TaskReference, progress: Int, due: LocalDate?, date: LocalDate, completion: Boolean) =
        next(snapshot.updateProgress(task, progress, due, date, completion))

    fun changeRepeat(task: TaskReference, date: LocalDate, today: LocalDate, action: RepeatAction) =
        next(snapshot.changeRepeat(task, date, today, action))

    fun schedule(
        reference: TaskReference, from: LocalDate?, to: LocalDate?, scope: String?, today: LocalDate,
    ) = next(snapshot.schedule(reference, from, to, scope, today))

    internal fun result(): WorkspaceSnapshot = snapshot
}
