package com.pace.app.agent

import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.displayLabel
import com.pace.app.domain.Arrangement
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.Task
import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun describeProposal(
    actions: List<JsonObject>, before: WorkspaceSnapshot, after: WorkspaceSnapshot?, date: LocalDate,
    showTaskTitles: Boolean = false,
): String {
    val originalTasks = before.tasks.associateBy(Task::id)
    val updatedTasks = after?.tasks?.associateBy(Task::id)
    val updatedRepeats by lazy { after?.let { RepeatPlan(it.tasks, it.repeatEvents, it.arrangements, date) } }
    return actions.groupBy { it.required("taskId") }.mapNotNull { (id, changes) ->
        val task = originalTasks[id] ?: return@mapNotNull null
        val lines = buildList {
            val edits = changes.filter { it.string("type") == "adjustTask" }
            if (edits.isNotEmpty()) {
                val original = before.arrangements.filter { it.taskId == id }.associateBy(Arrangement::date)
                if (after == null) addAll(plannedEdits(edits, task, original))
                else {
                    val updated = updatedTasks?.get(id)
                    if (updated != null) addAll(changedFields(task, updated))
                    val planned = after.arrangements.filter { it.taskId == id }.associateBy(Arrangement::date)
                    val delta = (original.keys + planned.keys).filter { original[it] != planned[it] }.sorted()
                    delta.mapNotNull(original::get).forEach { add("原安排 ${it.date} · ${it.scope}") }
                    delta.mapNotNull(planned::get).forEach { add("新安排 ${it.date} · ${it.scope}") }
                    if (delta.isNotEmpty() && delta.none { it in planned }) add("移除以上安排")
                }
            }
            val recurrence = changes.lastOrNull { it.string("type") == "updateRecurrence" }
            if (recurrence != null) {
                val updated = updatedTasks?.get(id)
                val oldRule = task.repeatSchedule?.rule
                val newRule = if (after == null) AgentCommands.recurrenceRule(recurrence) else updated?.repeatSchedule?.rule
                if (newRule != null && newRule != oldRule) {
                    add("重复规则 ${oldRule?.displayLabel() ?: "不重复"} → ${newRule.displayLabel()}")
                    val status = updated?.let { updatedRepeats?.status(it) }
                    if (status != null) {
                        val result = when {
                            status.stopped -> "重复仍为停止状态"
                            status.due != date -> "$date 无应做轮次"
                            status.skipped -> "$date 已跳过"
                            status.progress == 4 -> "$date 已完成"
                            after?.arrangements?.any { it.taskId == id && it.date == date && it.deferred } == true -> "$date 已暂移"
                            else -> "$date 应做"
                        }
                        val next = status.nextDue?.let { "下次 $it" } ?: "重复已结束".takeIf { status.ended }
                        add(listOfNotNull("接受后", result, next).joinToString(" · "))
                    }
                }
            }
            changes.filterNot { it.string("type") == "adjustTask" }.forEach { action ->
                when (action.string("type")) {
                    "updateRecurrence" -> Unit
                    "split" -> {
                        if (action["replaceToday"] == JsonPrimitive(true)) {
                            before.arrangements.firstOrNull { it.taskId == id && it.date == date }
                                ?.let { add("原安排 $date · ${it.scope}") }
                        }
                        add(describeAction(action, date))
                    }
                    "updateArrangement" -> {
                        val from = action.day("fromDate")
                        val source = before.arrangements.firstOrNull { it.taskId == id && it.date == from }
                        val target = originalTasks[action.string("toTaskId")]
                        if (source != null) add("原安排 ${source.date} · ${source.scope}")
                        if (from != null && target != null) {
                            val scope = action.string("scope")?.takeIf(String::isNotBlank) ?: source?.scope ?: target.title
                            add("新安排 $from · ${target.title} · $scope")
                        } else add("承接 $from 的安排")
                    }
                    else -> add(describeAction(action, date))
                }
            }
        }
        if (lines.isEmpty()) null
        else if (showTaskTitles) (listOf(task.title) + lines).joinToString("\n")
        else lines.joinToString("\n")
    }.joinToString("\n\n")
}

private fun changedFields(task: Task, updated: Task): List<String> = buildList {
    if (task.title != updated.title) add("名称 ${task.title} → ${updated.title}")
    if (task.description != updated.description) {
        add(if (updated.description.isBlank()) "清空说明" else "新说明\n${updated.description}")
    }
    if (task.expectedStart != updated.expectedStart) add(dateChange("预计开始", task.expectedStart, updated.expectedStart))
    if (task.expectedEnd != updated.expectedEnd) add(dateChange("预计结束", task.expectedEnd, updated.expectedEnd))
}

private fun plannedEdits(
    edits: List<JsonObject>, task: Task, original: Map<LocalDate, Arrangement>,
): List<String> = buildList {
    edits.forEach { action ->
        action.obj("patch")?.let { patch ->
            addAll(changedFields(task, task.copy(
                title = patch.string("title")?.trim() ?: task.title,
                description = if ("description" in patch) patch.string("description").orEmpty() else task.description,
                expectedStart = if ("startDate" in patch) patch.day("startDate") else task.expectedStart,
                expectedEnd = if ("expectedDate" in patch) patch.day("expectedDate") else task.expectedEnd,
            )))
        }
        action.array("arrangements").forEach { edit ->
            val from = edit.day("fromDate")
            val source = original[from]
            if (from != null) add(listOfNotNull("原安排 $from", source?.scope).joinToString(" · "))
            val target = edit.obj("target")
            val to = target?.day("date")
            if (to == null) add("移除以上安排")
            else {
                val scope = target.string("scope")?.takeIf(String::isNotBlank) ?: source?.scope ?: task.title
                add("新安排 $to · $scope")
            }
        }
    }
}

private fun dateChange(label: String, before: LocalDate?, after: LocalDate?) =
    "$label ${before ?: "未设置"} → ${after ?: "未设置"}"

private fun describeAction(action: JsonObject, date: LocalDate): String = when (action.string("type")) {
    "split" -> "添加步骤 " + action.array("steps").joinToString("、") { step ->
        val scope = step.string("todayScope")?.takeIf(String::isNotBlank)
        val schedule = if (action["replaceToday"] == JsonPrimitive(true)) "替换 $date 的原安排" else "安排到 $date"
        step.required("title") + (scope?.let { "（$schedule · $it）" } ?: "")
    }
    "setTaskDone" -> if (action["done"].toString() == "true") "完成任务" else "恢复任务"
    "stopRecurrence" -> "停止重复"
    "resumeRecurrence" -> "恢复重复"
    "deleteRecurringTask" -> "删除重复任务及已确认范围"
    "setOccurrenceDone" -> "${action.day("dueDate")} 应做轮次 · ${if (action["done"].toString() == "true") "完成" else "恢复"}"
    "skipOccurrence" -> "跳过 ${action.day("dueDate")} 应做轮次"
    "restoreOccurrence" -> "恢复 ${action.day("dueDate")} 应做轮次"
    else -> "更新任务"
}
