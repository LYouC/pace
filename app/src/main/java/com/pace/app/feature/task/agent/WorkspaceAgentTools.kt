package com.pace.app.feature.task.agent

import com.pace.app.core.model.ModelFailure
import com.pace.app.feature.task.data.MessageRow
import com.pace.app.feature.task.domain.Arrangement
import com.pace.app.feature.task.domain.ProposedTask
import com.pace.app.feature.task.domain.RepeatFrequency
import com.pace.app.feature.task.domain.Task
import java.time.DateTimeException
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MaxCapacityBufferMinutes = 15

internal class WorkspaceAgentTools(
    private val requestId: String,
    private val context: AgentContext,
    private val conversation: AgentConversationContext,
    private val earlierMessages: suspend (String, Int) -> List<MessageRow>,
    private val executionMode: AgentExecutionMode,
) {
    private val workspace = context.workspace
    private val staged = linkedMapOf<String, AgentChangeProposal>()
    private val saved = conversation.groups.associateBy { it.id }
    private val tree = workspace.tree
    private val savedCards = conversation.pending.filter { it.groupId != null }
    private var proposalNumber = 0
    val proposals: List<AgentChangeProposal> get() = staged.values.toList()
    val hasChanges: Boolean get() = staged.values.any { it.tasks.isNotEmpty() }
    private val direct get() = executionMode == AgentExecutionMode.Direct

    private fun rootOf(id: String): String = tree[id]?.let { tree.root(it).id } ?: id

    fun getTask(args: GetTask): JsonObject {
        val id = args.taskId
        val details = readTask(id, context.date)
        val rootId = rootOf(id)
        val groups = savedCards.filter { rootOf(it.taskId) == rootId && it.groupId !in staged }
            .mapNotNull { saved[it.groupId] }.distinctBy { it.id }.map { group ->
                groupJson(group.version, group.commands)
            }
        val stagedGroups = staged.values.filter { plan -> plan.tasks.any { it.id == rootId } }
            .map { plan -> groupJson(plan.version, plan.commands) }
        val changeGroups = if (direct) {
            mapOf("pendingGroups" to JsonArray(groups), "stagedGroups" to JsonArray(stagedGroups))
        } else mapOf("pendingGroups" to JsonArray(groups + stagedGroups))
        return JsonObject(details + changeGroups)
    }

    suspend fun readConversation(args: ReadConversation): JsonArray {
        val before = args.before ?: conversation.recent.firstOrNull()?.id
        val messages = before?.let { earlierMessages(it, args.limit.coerceIn(1, 40)) }.orEmpty()
        return JsonArray(messages.map {
            buildJsonObject {
                put("id", it.id)
                put("role", it.role.lowercase())
                put("text", it.text)
            }
        })
    }

    fun proposeChange(args: ProposeChange): JsonObject {
        val actions = args.actions
        val reason = args.reason.trim().ifEmpty { throw ModelFailure("请提供方案理由") }
        val groupId = args.groupId
        val revision = args.revision
        if ((groupId == null) != (revision == null)) throw ModelFailure("修订方案须同时提供组 ID 和版本")
        if (actions.isEmpty() && groupId == null) throw ModelFailure("请为新方案提供至少一项动作")
        val pending = groupId?.let(staged::get)
        if (direct && groupId != null && pending == null) {
            throw ModelFailure("直接执行只能修订本轮暂存组。已有待确认方案可以查阅，执行时请提交新的动作组。")
        }
        val previous = if (direct) null else groupId?.let(saved::get)
        if (groupId != null && (pending?.version ?: previous?.version)?.revision != revision) {
            throw ModelFailure("找不到该版本的待确认方案")
        }
        val version = "$requestId/${++proposalNumber}"
        val id = groupId ?: "$version/proposal"
        val proposal = AgentChangeProposal.preview(
            workspace, actions, ProposalVersion(id, version),
            if (pending != null) pending.replaces else previous?.version, reason,
        )
        val claimed = proposal.tasks.mapTo(hashSetOf(), ProposedTask::id)
        val conflicts = if (direct) emptyList() else savedCards.filter {
            it.groupId != id && it.groupId !in staged && rootOf(it.taskId) in claimed
        }
        val stagedConflicts = staged.values.filter { it.version.id != id && it.tasks.any { task -> task.id in claimed } }
        if (conflicts.isNotEmpty() || stagedConflicts.isNotEmpty()) {
            return buildJsonObject {
                put("ok", false)
                put("reason", "这些任务已有改动组。请用原组 ID 和版本提交完整修订。")
                put("groups", JsonArray(
                    conflicts.mapNotNull { saved[it.groupId]?.version }.distinct()
                        .plus(stagedConflicts.map { it.version }).map(::versionJson),
                ))
            }
        }
        if (proposal.tasks.isNotEmpty() || groupId != null) staged[id] = proposal
        return buildJsonObject {
            put("ok", true)
            put("status", when {
                proposal.tasks.isEmpty() -> "no_changes"
                direct -> "staged_for_execution"
                else -> "pending_confirmation"
            })
            if (proposal.tasks.isNotEmpty()) {
                put("group", versionJson(proposal.version))
                put(if (direct) "changes" else "cards", JsonArray(proposal.tasks.map { task ->
                    buildJsonObject {
                        put("taskId", task.id)
                        put("title", task.title)
                        put("changes", task.changes)
                    }
                }))
            }
        }
    }

    fun findTasks(args: FindTasks): JsonObject {
        val query = args.query?.trim().orEmpty()
        val status = args.status
        val matches = workspace.tasks.asSequence()
            .filter { it.title.contains(query, ignoreCase = true) && (status == null || it.done == (status == TaskSearchStatus.Completed)) }
            .sortedWith(compareByDescending<Task> { it.title.equals(query, ignoreCase = true) }.thenBy(Task::id)).toList()
        val offset = args.cursor?.let { cursor ->
            matches.indexOfFirst { it.id == cursor }.takeIf { it >= 0 }?.plus(1)
                ?: throw ModelFailure("任务查询游标已失效")
        } ?: 0
        val page = matches.drop(offset).take(20)
        return buildJsonObject {
            put("matches", JsonArray(page.map { task ->
                buildJsonObject {
                    put("id", task.id)
                    put("title", task.title)
                    put("parentId", task.parentId)
                    put("done", task.done)
                }
            }))
            if (offset + page.size < matches.size) put("nextCursor", page.last().id)
        }
    }

    fun listReminders(args: ListReminders): JsonObject {
        val from = parseDate(args.from, "起始日期")
        val to = parseDate(args.to, "结束日期")
        if (to.toEpochDay() - from.toEpochDay() !in 0L..365L || args.offset < 0) {
            throw ModelFailure("请核对查询范围，最长 366 天，翻页位置不能为负")
        }
        if (args.status !in listOf(null, "past", "upcoming")) throw ModelFailure("状态应为 past 或 upcoming")
        val upcoming = if (args.status == "past") emptyList() else workspace.reminders.upcoming(to, from)
        val past = if (args.status == "upcoming") emptyList() else workspace.reminderHistory
        val matches = (upcoming + past).filter { item ->
            item.at.toLocalDate() in from..to && (args.taskId == null || args.taskId == item.taskId)
        }
        return buildJsonObject {
            put("reminders", JsonArray(matches.drop(args.offset).take(30).map { item ->
                buildJsonObject {
                    put("taskId", item.taskId)
                    put("title", tree[item.taskId]?.title)
                    put("reminderId", item.reminderId)
                    put("date", item.at.toLocalDate().toString())
                    put("time", item.at.toLocalTime().toString())
                    put("status", if (item.at <= workspace.now) "past" else "upcoming")
                }
            }))
            if (args.offset < matches.size - 30) put("nextOffset", args.offset + 30)
        }
    }

    fun listArrangements(args: ListArrangements): JsonObject {
        val from = parseDate(args.from, "起始日期")
        val to = parseDate(args.to, "结束日期")
        if (to < from) throw ModelFailure("结束日期必须在起始日期之后")
        val status = args.status?.value
        val tasks = workspace.tasks.associateBy(Task::id)
        val displayedToday = workspace.displayedArrangements.filter { it.date == context.date }
        val effectivePending = context.pendingArrangements.mapTo(hashSetOf()) { it.taskId to it.date }
        val entries = (workspace.savedArrangements() + displayedToday).distinctBy { it.taskId to it.date }
            .filter { it.date in from..to || context.date in from..to && (it.taskId to it.date) in effectivePending }
            .sortedWith(compareBy(Arrangement::date, Arrangement::position, Arrangement::taskId))
            .mapNotNull { entry ->
                val task = tasks[entry.taskId] ?: return@mapNotNull null
                val state = when {
                    entry.deferred -> "deferred"
                    workspace.completedOn(task, entry.date) -> "completed"
                    workspace.status(task)?.skipped == true && entry.date == context.date -> "skipped"
                    else -> "pending"
                }
                if (status != null && status != state) return@mapNotNull null
                JsonObject(arrangementJson(entry, state) + mapOf(
                    "title" to JsonPrimitive(task.title), "parentId" to JsonPrimitive(task.parentId),
                    "carriedIntoToday" to JsonPrimitive(entry.date < context.date && (entry.taskId to entry.date) in effectivePending),
                ))
            }
        val offset = args.offset.coerceAtLeast(0)
        return buildJsonObject {
            put("arrangements", JsonArray(entries.drop(offset).take(30)))
            if (offset < entries.size - 30) put("nextOffset", offset + 30)
        }
    }

    private fun readTask(id: String, date: LocalDate): JsonObject {
        val tree = workspace.tree
        val task = tree[id] ?: return toolError("找不到该任务")
        val root = tree.root(task)
        val steps = tree.descendants(task)
        val saved = workspace.savedArrangements().filter { it.taskId == root.id }
        val effective = workspace.displayedArrangements.firstOrNull { it.date == date && it.taskId == root.id }
        val arrangements = if (effective != null && saved.none { it.date == date }) saved + effective else saved
        return buildJsonObject {
            put("task", taskJson(task, tree.percent(task), completedOn = workspace.ordinaryCompletedOn[id]))
            put("steps", JsonArray(steps.map { step ->
                val canAct = workspace.status(step)?.canAct
                taskJson(step, tree.percent(step), canAct, workspace.ordinaryCompletedOn[step.id])
            }))
            put("arrangements", JsonArray(arrangements.map { arrangement ->
                if (arrangement.date != date) return@map arrangementJson(arrangement)
                val status = workspace.status(root)
                val todayState = when {
                    status?.skipped == true -> "skipped"
                    effective == null && status?.stopped == true -> "stopped"
                    effective == null -> "unavailable"
                    root.done -> "completed"
                    arrangement.deferred -> "deferred"
                    else -> "pending"
                }
                arrangementJson(arrangement, todayState)
            }))
            root.repeatSchedule?.rule?.let { rule ->
                put("repeatRule", buildJsonObject {
                    put("rootId", root.id)
                    put("editable", task.id == root.id)
                    when (rule.frequency) {
                        RepeatFrequency.Daily -> put("frequency", "daily")
                        RepeatFrequency.Weekly -> {
                            put("frequency", "weekly")
                            put("weekdays", JsonArray(rule.weekdays.sorted().map { JsonPrimitive(it.value) }))
                        }
                        RepeatFrequency.DateRange -> {
                            put("frequency", "range")
                            put("start", rule.start?.toString())
                            put("end", rule.end?.toString())
                        }
                    }
                })
            }
            workspace.status(task)?.let {
                put("dueDate", it.due?.toString())
                put("nextDue", it.nextDue?.toString())
                put("canAct", it.canAct)
                put("stopped", it.stopped)
                put("ended", it.ended)
                put("skipped", it.skipped)
                val completed = workspace.completedRounds(it.rootId)
                put("completedCount", completed.size)
                put("completedRounds", JsonArray(completed.take(10).map { event ->
                    buildJsonObject {
                        put("dueDate", event.due.toString())
                        put("completedOn", event.completedOn.toString())
                    }
                }))
            }
        }
    }

    fun calculateCapacity(args: CalculateCapacity): JsonObject {
        val available = args.availableMinutes
        if (available < 0) throw ModelFailure("可用分钟数须为非负整数")
        val byId = workspace.tasks.associateBy(Task::id)
        val tree = workspace.tree
        val estimates = args.tasks.map {
            val task = byId[it.taskId] ?: throw ModelFailure("估时引用了不存在的任务")
            if (it.minutes < 0) throw ModelFailure("估时须为非负整数分钟数")
            Estimate(task, it.minutes, it.includesSteps)
        }
        if (estimates.distinctBy { it.task.id }.size != estimates.size) throw ModelFailure("每项任务只提交一次估时")
        val open = estimates.filterNot { it.task.done }
        val covering = open.filter(Estimate::includesSteps).mapTo(hashSetOf()) { it.task.id }
        val (tasks, included) = open.partition { item -> tree.ancestorsOf(item.task).none { it.id in covering } }
        val total = tasks.sumOf { it.minutes.toLong() }
        val remaining = available - total
        val buffer = remaining.coerceIn(0, MaxCapacityBufferMinutes.toLong()).toInt()
        var left = available - buffer
        val possible = tasks.filter {
            if (it.minutes > left) false else {
                left -= it.minutes
                true
            }
        }
        val fits = tasks.filter { it.minutes <= available }
        val alternativeBuffer = minOf(MaxCapacityBufferMinutes, available)
        return buildJsonObject {
            put("availableMinutes", available)
            put("totalMinutes", total)
            put("shortfall", (-remaining).coerceAtLeast(0))
            put("remainingMinutes", remaining)
            put("buffer", buffer)
            put("combination", JsonArray(possible.map { JsonPrimitive(it.task.id) }))
            put("fitsIndividually", JsonArray(fits.map { JsonPrimitive(it.task.id) }))
            put("conditionalAlternatives", JsonArray(fits.filter { it.minutes <= available - alternativeBuffer }.map { full ->
                buildJsonObject {
                    put("fullTaskId", full.task.id)
                    put("fullTask", full.task.title)
                    put("fullTaskMinutes", full.minutes)
                    put("partialWorkMinutes", available - full.minutes - alternativeBuffer)
                    put("bufferMinutes", alternativeBuffer)
                    put("condition", "在需要优先保住这项工作、其他工作可协商范围或截止时采用。剩余时段可交付的成果仍需核实。")
                }
            }))
            put("countedEstimates", JsonArray(tasks.map { estimate ->
                buildJsonObject {
                    put("taskId", estimate.task.id)
                    put("minutes", estimate.minutes)
                }
            }))
            put("includedInOtherEstimates", JsonArray(included.map { JsonPrimitive(it.task.id) }))
        }
    }

    private data class Estimate(val task: Task, val minutes: Int, val includesSteps: Boolean)

    private fun arrangementJson(arrangement: Arrangement, todayState: String? = null) = buildJsonObject {
        put("taskId", arrangement.taskId)
        put("date", arrangement.date.toString())
        put("scope", arrangement.scope)
        put("deferred", arrangement.deferred)
        if (todayState != null) put("todayState", todayState)
    }

    private fun taskJson(task: Task, progressPercent: Int? = null, canAct: Boolean? = null, completedOn: LocalDate? = null) = buildJsonObject {
        put("id", task.id)
        put("parentId", task.parentId)
        put("title", task.title)
        put("description", task.description)
        put("importance", task.importance?.name)
        put("showProgress", task.showProgress)
        if (task.parentId == null) put("reminders", JsonArray(task.reminders.filter {
            it.date == null || it.futureOnce(workspace.now)
        }.map { rule ->
            buildJsonObject {
                put("reminderId", rule.id)
                put("date", rule.date?.toString())
                put("time", rule.time.toString())
                put("overrides", buildJsonObject {
                    rule.overrides.filterKeys { it >= workspace.date }.forEach { (day, time) -> put(day.toString(), time?.toString()) }
                })
            }
        }))
        put("startDate", task.expectedStart?.toString())
        put("expectedDate", task.expectedEnd?.toString())
        put("done", task.done)
        put("progress", task.progress)
        if (progressPercent != null) put("progressPercent", progressPercent)
        if (canAct != null) put("canAct", canAct)
        if (completedOn != null) put("completedOn", completedOn.toString())
    }

    private fun groupJson(version: ProposalVersion, commands: String) = JsonObject(
        versionJson(version) + ("actions" to Json.parseToJsonElement(commands)),
    )

    private fun versionJson(version: ProposalVersion) = buildJsonObject {
        put("groupId", version.id)
        put("revision", version.revision)
    }

    private fun parseDate(value: String, label: String): LocalDate = try {
        LocalDate.parse(value)
    } catch (_: DateTimeException) {
        throw ModelFailure("$label 需要 YYYY-MM-DD 日期")
    }
}
