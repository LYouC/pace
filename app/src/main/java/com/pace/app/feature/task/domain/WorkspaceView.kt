package com.pace.app.feature.task.domain

import java.time.LocalDate

internal class WorkspaceView(
    private val snapshot: WorkspaceSnapshot,
    val date: LocalDate,
    val now: java.time.LocalDateTime = date.atStartOfDay(),
) {
    val reminders = ReminderPlan(snapshot, now)
    fun calendarReminders() = snapshot.calendarReminders(now)
    val reminderHistory by lazy { reminders.settle().history.sortedByDescending { it.at } }

    companion object {
        fun empty(date: LocalDate) = WorkspaceView(WorkspaceSnapshot(loaded = false), date)
    }

    private val repeats = RepeatPlan(snapshot.tasks, snapshot.repeatEvents, snapshot.arrangements, date)
    val loaded get() = snapshot.loaded
    val loadFailed get() = snapshot.loadFailed
    val repeating = snapshot.tasks.mapNotNull { task -> repeats.status(task)?.let { task.id to it } }.toMap()
    val tasks = snapshot.tasks.map { task -> repeating[task.id]?.let { task.copy(progress = it.progress) } ?: task }
    val displayedArrangements = repeats.displayedArrangements()
    val tree get() = plan.tree
    val repeatHistory = snapshot.repeatEvents.filter { it.completedOn != null }.groupBy(RepeatEvent::taskId)
    val ordinaryCompletedOn = snapshot.ordinaryCompletions.mapValues { it.value.date }
    val plan = TodayPlan(tasks, displayedArrangements, date, repeating, ordinaryCompletions = snapshot.ordinaryCompletions)

    fun status(task: Task) = repeating[task.id]
    fun completedRounds(taskId: String) = repeats.completed(taskId)
    fun completedOn(task: Task, due: LocalDate): Boolean =
        snapshot.tasks.firstOrNull { it.id == task.id }?.done == true ||
            snapshot.repeatEvents.any { it.taskId == task.id && it.due == due && it.progress == 4 }

    fun savedArrangements() = snapshot.arrangements

    fun preview(change: (WorkspaceDraft) -> WorkspaceDraft): WorkspaceChange {
        val tasks = describeWorkspaceChanges(snapshot, change(WorkspaceDraft(snapshot, now)).result())
        return WorkspaceChange(workspaceFingerprint(snapshot, tasks.map { it.id }), tasks)
    }
}
