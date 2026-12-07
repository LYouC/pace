package com.pace.app.agent

import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.displayLabel
import com.pace.app.domain.Arrangement
import com.pace.app.domain.InvalidTask
import com.pace.app.domain.Task
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskTree
import java.security.MessageDigest
import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal data class ProposalVersion(val id: String, val revision: String)

internal data class ProposedTask(val id: String, val title: String, val changes: String)

internal data class AgentChangeProposal(
    val version: ProposalVersion,
    val replaces: ProposalVersion?,
    val date: LocalDate,
    val reason: String,
    val actions: List<JsonObject>,
    val guard: String,
    val tasks: List<ProposedTask>,
) {
    val commands get() = JsonArray(actions).toString()

    companion object {
        fun preview(
            before: WorkspaceSnapshot,
            date: LocalDate,
            actions: List<JsonObject>,
            version: ProposalVersion,
            replaces: ProposalVersion?,
            reason: String,
        ): AgentChangeProposal {
            val after = AgentCommands.apply(before, actions, date, date, version.id)
            val tasks = describeChanges(before, after)
            return AgentChangeProposal(version, replaces, date, reason, actions, fingerprint(before, tasks.map { it.id }), tasks)
        }

        fun applyConfirmed(
            before: WorkspaceSnapshot,
            date: LocalDate,
            today: LocalDate,
            actions: List<JsonObject>,
            groupId: String,
            expectedGuard: String,
            approved: List<ProposedTask>,
        ): WorkspaceSnapshot {
            if (fingerprint(before, approved.map { it.id }) != expectedGuard) throw InvalidTask(TaskError.Changed)
            val after = AgentCommands.apply(before, actions, date, today, groupId)
            if (describeChanges(before, after).toSet() != approved.toSet()) throw InvalidTask(TaskError.Changed)
            return after
        }
    }
}

private fun fingerprint(snapshot: WorkspaceSnapshot, rootIds: List<String>): String {
    val tree = TaskTree(snapshot.tasks)
    val tasks = snapshot.tasks.filter { tree.root(it).id in rootIds }.sortedBy(Task::id)
    val ids = tasks.mapTo(hashSetOf(), Task::id)
    val state = buildString {
        tasks.forEach { appendLine(it) }
        snapshot.arrangements.filter { it.taskId in ids }
            .sortedWith(compareBy(Arrangement::taskId, Arrangement::date)).forEach { appendLine(it) }
        snapshot.repeatEvents.filter { it.taskId in ids }
            .sortedWith(compareBy({ it.taskId }, { it.due })).forEach { appendLine(it) }
    }
    return MessageDigest.getInstance("SHA-256").digest(state.encodeToByteArray()).joinToString("") { "%02x".format(it) }
}

private fun describeChanges(before: WorkspaceSnapshot, after: WorkspaceSnapshot): List<ProposedTask> {
    val beforeTree = TaskTree(before.tasks)
    val afterTree = TaskTree(after.tasks)
    val beforeTasks = before.tasks.associateBy(Task::id)
    val afterTasks = after.tasks.associateBy(Task::id)
    val beforeArrangements = before.arrangements.groupBy(Arrangement::taskId)
    val afterArrangements = after.arrangements.groupBy(Arrangement::taskId)
    val beforeEvents = before.repeatEvents.groupBy { it.taskId }
    val afterEvents = after.repeatEvents.groupBy { it.taskId }
    val roots = linkedMapOf<Task, MutableList<String>>()
    for (id in beforeTasks.keys + afterTasks.keys) {
        val old = beforeTasks[id]
        val new = afterTasks[id]
        val task = new ?: requireNotNull(old)
        val originalRoot = old?.let(beforeTree::root)
        val root = new?.let(afterTree::root) ?: afterTasks[originalRoot?.id] ?: requireNotNull(originalRoot)
        val removedRoot = root.id !in afterTasks
        val prefix = if (task.id == root.id) "" else "${task.title} · "
        val added = new != null && old == null
        val oldArrangements = beforeArrangements[id].orEmpty().associateBy(Arrangement::date)
        val newArrangements = afterArrangements[id].orEmpty().associateBy(Arrangement::date)
        val oldEvents = beforeEvents[id].orEmpty().associateBy { it.due }
        val newEvents = afterEvents[id].orEmpty().associateBy { it.due }
        val lines = buildList {
            if (new == null) {
                add(if (task.id == root.id) "删除任务" else "删除步骤 ${task.title}")
                if (oldArrangements.isNotEmpty()) add(prefix + "移除 ${oldArrangements.size} 条安排")
                if (oldEvents.isNotEmpty()) add(prefix + "移除 ${oldEvents.size} 条轮次记录")
            } else {
                if (added) add(if (task.id == root.id) "新建任务" else "新增步骤 ${task.title}")
                if (old != null && old.title != new.title) add("名称 ${old.title} → ${new.title}")
                if (old?.description.orEmpty() != new.description) {
                    add(prefix + if (new.description.isBlank()) "清空说明" else "说明：${new.description}")
                }
                if (old?.expectedStart != new.expectedStart) add("预计开始 ${old?.expectedStart ?: "未设置"} → ${new.expectedStart ?: "未设置"}")
                if (old?.expectedEnd != new.expectedEnd) add("预计结束 ${old?.expectedEnd ?: "未设置"} → ${new.expectedEnd ?: "未设置"}")
                if ((old?.done ?: false) != new.done) add(prefix + if (new.done) "标记完成" else "恢复待做")
                val oldRule = old?.repeatSchedule?.rule
                val newRule = new.repeatSchedule?.rule
                if (oldRule != newRule) add("重复规则 ${oldRule?.displayLabel() ?: "不重复"} → ${newRule?.displayLabel() ?: "不重复"}")
                if (old?.repeatSchedule?.stoppedOn != new.repeatSchedule?.stoppedOn) {
                    add(if (new.repeatSchedule?.stoppedOn == null) "恢复重复" else "停止重复")
                }
                for (date in (oldArrangements.keys + newArrangements.keys).sorted()) {
                    val previous = oldArrangements[date]
                    val next = newArrangements[date]
                    if (previous != null && (previous.scope != next?.scope || previous.deferred != next?.deferred)) {
                        add(prefix + "原安排 $date · ${previous.scope}")
                    }
                    if (next != null && (previous?.scope != next.scope || previous?.deferred != next.deferred)) {
                        add(prefix + "${if (next.deferred) "暂移" else "新安排"} $date · ${next.scope}")
                    } else if (previous != null && next == null) add(prefix + "移除 $date 的安排")
                }
                for (date in (oldEvents.keys + newEvents.keys).sorted()) {
                    val previous = oldEvents[date]
                    val next = newEvents[date]
                    if ((previous?.skipped ?: false) != (next?.skipped ?: false)) {
                        add(prefix + if (next?.skipped == true) "跳过 $date 应做轮次" else "恢复 $date 应做轮次")
                    }
                    if ((previous?.progress == 4) != (next?.progress == 4)) {
                        add(prefix + if (next?.progress == 4) "完成 $date 应做轮次" else "撤销 $date 应做轮次完成")
                    }
                }
            }
        }
        if (lines.isNotEmpty()) roots.getOrPut(if (removedRoot) requireNotNull(originalRoot) else root, ::mutableListOf).addAll(lines)
    }
    return roots.map { (root, lines) -> ProposedTask(root.id, root.title, lines.distinct().joinToString("\n")) }
}
