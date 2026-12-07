package com.pace.app.agent

import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.data.ReportedEnergy
import com.pace.app.data.statusLabel
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.Importance
import com.pace.app.domain.Task
import com.pace.app.domain.TaskTree
import com.pace.app.domain.TodayGroup
import com.pace.app.domain.TodayPlan
import com.pace.app.domain.isExpectedOn
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val deviceLocalTimeFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm VV", Locale.ROOT)

internal class AgentContext(
    private val snapshot: WorkspaceSnapshot,
    private val now: ZonedDateTime,
    private val focusedId: String?,
    private val energy: ReportedEnergy?,
    private val preference: String,
    private val query: String = "",
) {
    val date = now.toLocalDate()
    private val repeats = RepeatPlan(snapshot.tasks, snapshot.repeatEvents, snapshot.arrangements, date)
    private val displayed = snapshot.tasks.map(repeats::displayTask)
    private val displayedById = displayed.associateBy(Task::id)
    private val tree = TaskTree(displayed)
    private val plan = TodayPlan(displayed, repeats.displayedArrangements(), date)
    private val savedToday = snapshot.arrangements.filter { it.date == date }.associateBy { it.taskId }
    private val focused = displayedById[focusedId]
    private val pending = plan.pendingGroups.flatMap(TodayGroup::assigned)
    private val upcoming = plan.recentGroups.flatMap(TodayGroup::assigned).filter {
        it.isExpectedOn(date) && plan.arrangement(it)?.deferred != false
    }

    val hasTodayWork = pending.isNotEmpty() || upcoming.isNotEmpty()
    val analysisRootIds: Set<String> = (pending + upcoming).mapTo(hashSetOf()) { tree.root(it).id }
    val outstandingPast get() = plan.outstandingPast

    fun proposal(): Adjustment? {
        val task = upcoming.firstOrNull() ?: return null
        val step = tree.descendants(task).firstOrNull {
            !it.done && plan.arrangement(it)?.deferred != false
        }
        val target = step ?: task
        return proposeArrangement(
            snapshot, target.id, target.title, date, target.title,
            if (step == null) "预计日期覆盖今天，可以为这项任务安排本次推进范围。"
            else "「${task.title}」的预计日期覆盖今天，可以先完成这个步骤。",
        )
    }

    private val renderedText by lazy { buildText() }

    fun text(): String = renderedText

    private fun buildText(): String = buildString {
        appendLine("本轮设备本地时间 ${now.format(deviceLocalTimeFormat)}")
        val energyLabel = energy?.value.statusLabel
        if (energy == null) {
            appendLine("当前能量 $energyLabel")
        } else {
            appendLine("用户手动报告能量 $energyLabel，记录于 ${energy.updatedAt}")
        }
        if (preference.isNotBlank()) appendLine("用户明确偏好 $preference")
        if (focused != null) {
            appendLine("当前任务")
            appendTask(focused)
        }
        val mentioned = displayed.filter { it.id != focusedId && query.contains(it.title, ignoreCase = true) }.take(10)
        if (mentioned.isNotEmpty()) {
            appendLine("用户提到的任务")
            mentioned.forEach { appendTask(it) }
        }
        appendLine("当天安排")
        pending.forEach { appendTask(it) }
        appendLine("预计日期覆盖今天")
        upcoming.forEach { appendTask(it) }
        val deferred = displayed.filter { !it.done && plan.arrangement(it)?.deferred == true }
        val skipped = displayed.filter { repeats.status(it)?.directlySkipped == true }
        val completed = plan.completedGroups.flatMap(TodayGroup::assigned)
        val recentResults = snapshot.ordinaryCompletedOn.entries.asSequence()
            .filter { it.value <= date }
            .sortedByDescending { it.value }
            .mapNotNull { displayedById[it.key]?.takeIf(Task::done) }
            .take(10).toList()
        val contextRoots = (listOfNotNull(focused) + mentioned + deferred + skipped + completed + recentResults)
            .map(tree::root).filterNot(Task::done).mapTo(analysisRootIds.toMutableSet(), Task::id)
        val contextTasks = displayed.filter { tree.root(it).id in contextRoots }
        val listed = (pending + upcoming + deferred + skipped + completed + recentResults + mentioned + listOfNotNull(focused))
            .mapTo(hashSetOf(), Task::id)
        val related = contextTasks.filterNot { it.id in listed }
        if (related.isNotEmpty()) {
            appendLine("关联任务与步骤")
            related.forEach { appendTask(it) }
        }
        appendLine("今天暂移")
        deferred.forEach { appendTask(it) }
        if (skipped.isNotEmpty()) {
            appendLine("今天跳过")
            skipped.forEach { appendTask(it) }
        }
        if (completed.isNotEmpty()) {
            appendLine("今日已完成")
            completed.forEach { appendTask(it) }
        }
        val otherResults = recentResults.filterNot { task -> completed.any { it.id == task.id } }
        if (otherResults.isNotEmpty()) {
            appendLine("最近记录的完成结果")
            otherResults.forEach { appendTask(it) }
        }
        val historyIds = contextTasks.mapTo(hashSetOf(), Task::id)
        (recentResults + mentioned + completed + listOfNotNull(focused)).mapTo(historyIds, Task::id)
        val previousArrangements = snapshot.arrangements.asSequence()
            .filter { it.taskId in historyIds && it.date < date }
            .sortedByDescending { it.date }
            .take(10).toList()
        if (previousArrangements.isNotEmpty()) {
            appendLine("相关历史安排（原日期与范围）")
            previousArrangements.forEach {
                val task = displayedById.getValue(it.taskId)
                appendLine("${it.date} · ${task.title} · ${it.scope}${if (it.deferred) " · 曾暂移" else ""}")
            }
        }
        if (outstandingPast.isNotEmpty()) appendLine("未完成的旧安排 ${outstandingPast.size} 项")
    }

    private fun StringBuilder.appendTask(task: Task) {
        val arrangement = plan.arrangement(task)
        val importance = when (task.importance) {
            Importance.Critical -> "关键"
            Importance.High -> "优先"
            Importance.Normal -> "常规"
            Importance.Optional -> "可选"
            null -> null
        }
        val repeat = repeats.status(task)
        val range = when {
            arrangement?.deferred == true -> "暂移范围 ${arrangement.scope}"
            arrangement != null && arrangement.date < date -> "待推进范围 ${arrangement.scope} · 原排入日 ${arrangement.date}"
            arrangement != null -> "今日范围 ${arrangement.scope}"
            repeat != null && repeat.due == date && repeat.skipped -> savedToday[task.id]?.let { "跳过范围 ${it.scope}" }
            else -> null
        }
        appendLine(
            "ID ${task.id} · ${task.title} · ${if (task.done) "已完成" else "未完成"}" +
                (task.parentId?.let { " · 上级 ID $it" } ?: "") +
                " · 进度 ${tree.percent(task)}%" +
                (snapshot.ordinaryCompletedOn[task.id]?.let { " · 记录完成 $it" } ?: "") +
                (importance?.let { " · 重要性 $it" } ?: "") +
                (task.expectedStart?.let { " · 预计开始 $it" } ?: "") +
                (task.expectedEnd?.let { " · 预计结束 $it" } ?: "") +
                (range?.let { " · $it" } ?: "") +
                (repeat?.due?.let { " · 应做日 $it" } ?: "") +
                (if (repeat?.skipped == true) " · 已跳过" else "") +
                (if (repeat?.stopped == true) " · 已停止" else "") +
                (if (repeat?.ended == true) " · 重复已结束" else ""),
        )
        if (task.description.isNotBlank()) appendLine(task.description)
    }
}

internal fun proposeArrangement(
    snapshot: WorkspaceSnapshot, taskId: String, title: String, date: LocalDate, scope: String, reason: String,
): Adjustment {
    val action = buildJsonObject {
        put("type", "adjustTask")
        put("mode", "proposal")
        put("taskId", taskId)
        put("arrangements", JsonArray(listOf(buildJsonObject {
            put("target", buildJsonObject {
                put("date", date.toString())
                put("scope", scope)
            })
        })))
    }
    val actions = listOf(action)
    return Adjustment(taskId, title, date, "安排到 $date · $scope", reason,
        JsonArray(actions).toString(), AgentCommands.guard(snapshot, actions, date))
}
