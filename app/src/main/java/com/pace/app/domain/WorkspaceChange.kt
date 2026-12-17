package com.pace.app.domain

import com.pace.app.displayLabel
import java.security.MessageDigest

internal data class ProposedTask(val id: String, val title: String, val changes: String)

internal data class WorkspaceChange(val guard: String, val tasks: List<ProposedTask>)

internal fun workspaceFingerprint(snapshot: WorkspaceSnapshot, rootIds: List<String>): String {
    val tree = TaskTree(snapshot.tasks)
    val tasks = snapshot.tasks.filter { tree.root(it).id in rootIds }.sortedBy(Task::id)
    val ids = tasks.mapTo(hashSetOf(), Task::id)
    val state = buildString {
        // Keep guards on existing v1 proposals valid until their tasks actually change.
        tasks.forEach { task ->
            val record = task.toString()
            appendLine(if (task.reminders.isEmpty()) record.removeSuffix(", reminders=[])") + ")" else record)
        }
        snapshot.arrangements.filter { it.taskId in ids }
            .sortedWith(compareBy(Arrangement::taskId, Arrangement::date)).forEach { appendLine(it) }
        snapshot.repeatEvents.filter { it.taskId in ids }
            .sortedWith(compareBy({ it.taskId }, { it.due })).forEach { appendLine(it) }
    }
    return MessageDigest.getInstance("SHA-256").digest(state.encodeToByteArray()).joinToString("") { "%02x".format(it) }
}

internal fun describeWorkspaceChanges(before: WorkspaceSnapshot, after: WorkspaceSnapshot): List<ProposedTask> {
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
            val prior = old?.reminders.orEmpty().associateBy { it.id }
            val current = new?.reminders.orEmpty().associateBy { it.id }
            for (key in prior.keys + current.keys) {
                val from = prior[key]
                val to = current[key]
                if (from == to) continue
                add(when {
                    from == null -> "添加提醒 ${requireNotNull(to).label()}"
                    to == null -> "取消提醒 ${from.label()}"
                    else -> "提醒 ${from.label()} → ${to.label()}"
                })
            }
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
                if (old?.importance != new.importance) {
                    add(prefix + "重要性 ${old?.importance.displayLabel()} → ${new.importance.displayLabel()}")
                }
                if ((old?.showProgress ?: false) != new.showProgress) {
                    add(prefix + if (new.showProgress) "开启显示进度" else "关闭显示进度")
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
                    if (previous != null && (next == null || previous.scope != next.scope || previous.deferred != next.deferred)) {
                        add(prefix + "原安排 $date · ${previous.scope}")
                    }
                    if (next != null && (previous == null || previous.scope != next.scope || previous.deferred != next.deferred)) {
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
