package com.pace.app.feature.task.domain

import java.time.LocalDate

internal suspend fun setTodaySkipped(
    tasks: List<TaskReference>,
    date: LocalDate,
    skipped: Boolean,
    today: () -> LocalDate,
    update: suspend ((WorkspaceSnapshot) -> WorkspaceSnapshot) -> TaskResult,
): SkipTodayResult {
    if (tasks.isEmpty()) return SkipTodayResult()
    var receipt = SkipTodayResult()
    val result = update { before ->
        if (date != today()) throw InvalidTask(TaskError.DateChanged)
        val plan = RepeatPlan(before.tasks, before.repeatEvents, before.arrangements, date)
        val changes = plan.setSkippedTogether(tasks, skipped)
        val withEvents = before.copy(repeatEvents = changes.events)
        receipt = SkipTodayResult(applied = changes.applied, errors = changes.errors)
        if (!skipped || changes.applied.isEmpty()) {
            withEvents
        } else {
            val displayed = plan.displayedArrangements().filter { it.date == date }
            val occupied = before.arrangements.filter { it.date == date }.mapTo(hashSetOf(), Arrangement::taskId)
            // Preserve all the positions that today's implicit arrangements held before the skip.
            val arranged = before.arrangements + displayed.filterNot { it.taskId in occupied }
            val remaining = RepeatPlan(before.tasks, changes.events, arranged, date)
                .displayedArrangements().count { it.date == date }
            receipt = receipt.copy(removedArrangements = displayed.size - remaining)
            withEvents.copy(arrangements = arranged)
        }
    }
    return when (result) {
        TaskResult.Saved -> receipt
        is TaskResult.Failed -> SkipTodayResult(errors = listOf(result.error))
    }
}

internal suspend fun applyDetailAction(
    task: TaskReference,
    action: DetailAction,
    date: LocalDate,
    repeatDue: LocalDate?,
    expectedDescendants: List<TaskReference>?,
    today: () -> LocalDate,
    update: suspend ((WorkspaceSnapshot) -> WorkspaceSnapshot) -> TaskResult,
): DetailActionResult {
    var applied: DetailActionResult? = null
    val result = update { current ->
        val actualDate = today()
        val next = when (action) {
            DetailAction.Complete, DetailAction.Restore -> current.updateProgress(
                task, if (action == DetailAction.Complete) 4 else 0, repeatDue, actualDate, completion = true,
            )
            DetailAction.StopRepeat, DetailAction.ResumeRepeat -> current.changeRepeat(
                task, date, actualDate, if (action == DetailAction.StopRepeat) RepeatAction.Stop else RepeatAction.Resume,
            )
            DetailAction.Delete -> current.delete(task, actualDate, expectedDescendants ?: throw InvalidTask(TaskError.Changed))
        }
        applied = if (action == DetailAction.Delete) {
            val parentId = current.tasks.first { it.id == task.id }.parentId
            val before = current.tasks.firstOrNull { it.id == parentId }
            val after = next.tasks.firstOrNull { it.id == parentId }
            val revision = if (before != null && after != null) {
                DetailActionResult.ParentRevision(before.reference, after.reference)
            } else null
            DetailActionResult.Deleted(revision)
        } else {
            val updatedTask = next.tasks.first { it.id == task.id }
            val repeat = RepeatPlan(next.tasks, next.repeatEvents, next.arrangements, actualDate).status(updatedTask)
            DetailActionResult.Applied(
                repeat?.let { updatedTask.copy(progress = it.progress) } ?: updatedTask, repeat,
            )
        }
        next
    }
    return when (result) {
        TaskResult.Saved -> checkNotNull(applied)
        is TaskResult.Failed -> DetailActionResult.Failed(result.error)
    }
}

internal fun WorkspaceSnapshot.edit(
    edit: TaskEdit, date: LocalDate, now: java.time.LocalDateTime = date.atStartOfDay(),
): WorkspaceSnapshot {
    val saved = TaskTree(tasks).edit(if (edit.repeatDue == null) edit else edit.copy(progress = null), date)
    val updatedTasks = if (edit.reminders == null) saved else saved.map { task ->
        if (task.id == (edit.task?.id ?: edit.newTaskId)) task.withReminders(edit.reminders, now) else task
    }
    val repeatProgress = edit.progress
    val repeatDue = edit.repeatDue
    val events = if (repeatProgress != null && repeatDue != null && edit.task != null) {
        val edited = updatedTasks.first { it.id == edit.task.id }
        val plan = RepeatPlan(updatedTasks, repeatEvents, arrangements, date)
        edit.expectedRepeatProgress?.let { expected ->
            val status = plan.status(edited)
            if (status == null || status.due != repeatDue || !status.canAct || status.progress != expected) {
                throw InvalidTask(TaskError.Changed)
            }
        }
        plan.setProgress(edited.reference, repeatDue, repeatProgress, completion = false, nextCompletion = ::nextCompletion)
    } else repeatEvents
    val completedId = if (repeatDue == null && edit.progress == 4) edit.task?.id ?: edit.newTaskId else null
    val next = withTaskChanges(updatedTasks, completedId, date).copy(repeatEvents = events)
    if (edit.task == null) {
        if (!edit.enqueueOnCreate || tasks.any { it.id == edit.newTaskId }) return next
        val created = updatedTasks.first { it.id == edit.newTaskId }
        if (created.done || created.repeatSchedule != null) return next
        return next.changeToday(created.reference, date, date, TodayAction.Enqueue)
    }
    val editedId = edit.task.id
    return if (tasks.none { it.parentId == editedId } && updatedTasks.any { it.parentId == editedId }) {
        next.resetManualRoundProgress(editedId, date)
    } else next
}

internal fun WorkspaceSnapshot.updateProgress(
    task: TaskReference,
    value: Int,
    due: LocalDate?,
    date: LocalDate,
    completion: Boolean,
): WorkspaceSnapshot {
    val target = tasks.firstOrNull { it.id == task.id } ?: throw InvalidTask(TaskError.Missing)
    val plan = RepeatPlan(tasks, repeatEvents, arrangements, date)
    if (plan.status(target) != null) {
        val expected = due ?: throw InvalidTask(TaskError.RepeatUnavailable)
        return copy(repeatEvents = plan.setProgress(task, expected, value, completion, ::nextCompletion))
    }
    if (due != null) throw InvalidTask(TaskError.RepeatUnavailable)
    val tree = TaskTree(tasks)
    val updated = if (completion) tree.setCompleted(task, value == 4) else tree.setProgress(task, value)
    return withTaskChanges(updated, task.id.takeIf { value == 4 }, date)
}

private fun WorkspaceSnapshot.withTaskChanges(updated: List<Task>, completedId: String?, date: LocalDate): WorkspaceSnapshot {
    val retainedCompletions = if (ordinaryCompletions.isEmpty()) ordinaryCompletions else {
        val retained = updated.filter(Task::done).mapTo(hashSetOf(), Task::id)
        ordinaryCompletions.filterKeys { it in retained }
    }
    val completions = if (completedId != null && tasks.none { it.id == completedId && it.done }) {
        val tree = TaskTree(updated)
        val completed = tree[completedId]
        if (completed != null && completed.done && tree.root(completed).repeatSchedule == null) {
            retainedCompletions + (completedId to nextCompletion(date))
        } else retainedCompletions
    } else retainedCompletions
    return copy(tasks = updated, ordinaryCompletions = completions)
}

internal suspend fun deleteTaskBranches(
    requests: List<TaskDeletionRequest>,
    today: () -> LocalDate,
    update: suspend ((WorkspaceSnapshot) -> WorkspaceSnapshot) -> TaskResult,
): DeleteTasksResult {
    if (requests.isEmpty()) return DeleteTasksResult()
    val removed = mutableListOf<TaskDeletionRequest>()
    val errors = mutableListOf<TaskError>()
    val batch = update { original ->
        val date = today()
        var next = original
        for (request in requests) {
            try {
                next = next.delete(request.task, date, request.descendants)
                removed.add(request)
            } catch (failure: InvalidTask) {
                errors.add(failure.error)
            }
        }
        next
    }
    if (batch is TaskResult.Failed) {
        val retrySeparately = batch.error == TaskError.Storage && requests.size > 1 && removed.isNotEmpty()
        removed.clear()
        errors.clear()
        if (retrySeparately) {
            // A rolled-back write can still contain independently deletable branches.
            for (request in requests) {
                when (val result = update { it.delete(request.task, today(), request.descendants) }) {
                    TaskResult.Saved -> removed.add(request)
                    is TaskResult.Failed -> errors.add(result.error)
                }
            }
        } else {
            repeat(requests.size) { errors.add(batch.error) }
        }
    }
    val ids = buildList {
        for (request in removed) {
            add(request.task.id)
            request.descendants.mapTo(this, TaskReference::id)
        }
    }
    return DeleteTasksResult(ids, errors)
}

internal fun WorkspaceSnapshot.delete(
    task: TaskReference, date: LocalDate, expectedDescendants: List<TaskReference>? = null,
): WorkspaceSnapshot {
    val remaining = TaskTree(tasks).delete(task, expectedDescendants)
    val ids = remaining.mapTo(hashSetOf(), Task::id)
    val next = copy(
        tasks = remaining,
        history = history.filter { it.taskId in ids },
        arrangements = arrangements.filter { it.taskId in ids },
        repeatEvents = repeatEvents.filter { it.taskId in ids },
        ordinaryCompletions = ordinaryCompletions.filterKeys { it in ids },
    )
    val parentId = tasks.first { it.id == task.id }.parentId ?: return next
    return if (remaining.none { it.parentId == parentId }) next.resetManualRoundProgress(parentId, date) else next
}

private fun WorkspaceSnapshot.resetManualRoundProgress(id: String, date: LocalDate): WorkspaceSnapshot {
    val task = tasks.first { it.id == id }
    val status = RepeatPlan(tasks, repeatEvents, arrangements, date).status(task) ?: return this
    val due = status.due ?: return this
    return copy(repeatEvents = repeatEvents.map { event ->
        if (event.taskId == id && event.due == due && event.progress in 1..3) event.copy(progress = 0) else event
    })
}

internal fun WorkspaceSnapshot.changeToday(
    task: TaskReference,
    date: LocalDate,
    currentDate: LocalDate,
    action: TodayAction,
): WorkspaceSnapshot {
    if (date != currentDate) throw InvalidTask(TaskError.DateChanged)
    val repeats = RepeatPlan(tasks, repeatEvents, arrangements, date)
    val statuses = tasks.mapNotNull { item -> repeats.status(item)?.let { item.id to it } }.toMap()
    val lastStoredPosition = arrangements.filter { it.date == date }.maxOfOrNull(Arrangement::position) ?: -1
    val effective = TodayPlan(
        tasks.map(repeats::displayTask), repeats.displayedArrangements(), date, statuses, lastStoredPosition,
    )
    val entries = effective.change(task, action)
    val stored = arrangements.associateBy { it.date to it.taskId }
    val changed = entries.filter { it.date == date || stored[it.date to it.taskId]?.let { old -> old != it } == true }
        .associateBy { it.date to it.taskId }
    val retained = arrangements.filterNot { (it.date to it.taskId) in changed }
    // A repeat hidden by a skip or pause still has a stored queue entry.
    val remaining = if (action == TodayAction.Focus) retained.map { entry ->
        if (entry.date == date && entry.focused) entry.copy(focused = false) else entry
    } else retained
    return copy(arrangements = remaining + changed.values)
}

internal fun WorkspaceSnapshot.changeRepeat(
    task: TaskReference,
    date: LocalDate,
    currentDate: LocalDate,
    action: RepeatAction,
): WorkspaceSnapshot {
    if (date != currentDate) throw InvalidTask(TaskError.DateChanged)
    val plan = RepeatPlan(tasks, repeatEvents, arrangements, date)
    return when (action) {
        RepeatAction.Skip -> {
            val events = plan.setSkipped(task, date, true)
            val occupied = arrangements.filter { it.date == date }.mapTo(hashSetOf(), Arrangement::taskId)
            // Persist today's generated slots before hiding the skipped group.
            val generated = plan.displayedArrangements().filter { it.date == date && it.taskId !in occupied }
            copy(arrangements = arrangements + generated, repeatEvents = events)
        }
        RepeatAction.UndoSkip -> copy(repeatEvents = plan.setSkipped(task, date, false))
        RepeatAction.Stop, RepeatAction.Resume ->
            copy(tasks = plan.setStopped(task, action == RepeatAction.Stop))
    }
}

internal fun WorkspaceSnapshot.schedule(
    reference: TaskReference, from: LocalDate?, to: LocalDate?, scope: String?, today: LocalDate,
): WorkspaceSnapshot {
    val task = tasks.firstOrNull { it.id == reference.id } ?: throw InvalidTask(TaskError.Missing)
    if (task.version != reference.version) throw InvalidTask(TaskError.Changed)
    if (task.parentId != null) throw InvalidTask(TaskError.ArrangementUnavailable)

    val existing = arrangements.firstOrNull { it.taskId == task.id && it.date == to }
    if (task.repeatSchedule != null) {
        if (to != today || from != null && from != today) throw InvalidTask(TaskError.ArrangementUnavailable)
        val plan = RepeatPlan(tasks, repeatEvents, arrangements, today)
        if (plan.status(task)?.canArrange != true) throw InvalidTask(TaskError.ArrangementUnavailable)
        if (from != null && existing == null) throw InvalidTask(TaskError.ArrangementSourceMissing)

        val deferred = existing?.deferred == true
        val active = if (deferred) changeToday(reference, today, today, TodayAction.Enqueue) else this
        val entry = if (deferred) active.arrangements.first { it.taskId == task.id && it.date == today }
            else plan.displayedArrangements().first { it.taskId == task.id }
        val updated = entry.copy(scope = scope?.takeIf(String::isNotBlank) ?: entry.scope)
        return active.copy(arrangements = active.arrangements.filterNot { it.taskId == task.id && it.date == today } + updated)
    }

    val previous = from?.let { date ->
        arrangements.firstOrNull { it.taskId == task.id && it.date == date }
            ?: throw InvalidTask(TaskError.ArrangementSourceMissing)
    }
    if (to == null) {
        if (previous == null) throw InvalidTask(TaskError.ArrangementUnavailable)
        return copy(arrangements = arrangements - previous)
    }
    if (task.done || existing != null && existing != previous && !(from == null && existing.deferred)) {
        throw InvalidTask(TaskError.ArrangementUnavailable)
    }

    val range = scope?.takeIf(String::isNotBlank) ?: previous?.scope ?: existing?.scope ?: task.title
    if (previous != null && from == to) {
        return copy(arrangements = arrangements.map { if (it == previous) it.copy(scope = range) else it })
    }
    val position = (arrangements.filter { it.date == to }.maxOfOrNull(Arrangement::position) ?: -1) + 1
    val entry = Arrangement(to, task.id, position, range)
    return copy(arrangements = arrangements.filterNot { it == previous || it == existing } + entry)
}
