package com.pace.app.agent

import ai.koog.prompt.Prompt
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.streaming.StreamFrame
import com.pace.app.data.MessageRow
import com.pace.app.data.ModelCredentials
import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.domain.Arrangement
import com.pace.app.domain.InvalidTask
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.Task
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskTree
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private const val MaxCapacityBufferMinutes = 15
private const val MaximumModelCalls = 24

internal data class PreparedTurn(
    val text: String,
    val proposals: List<AgentChangeProposal> = emptyList(),
)

internal class AgentToolRunner(private val transport: KoogModelTransport = KoogModelTransport()) {
    suspend fun respond(
        credentials: ModelCredentials,
        request: MessageRow,
        snapshot: WorkspaceSnapshot,
        context: AgentContext,
        conversation: AgentConversationContext,
        readConversation: suspend (String, Int) -> List<MessageRow>,
        onPreview: (String) -> Unit,
        onRequest: ((String) -> Unit)? = null,
    ): PreparedTurn {
        val prompt = Prompt.builder(request.id).system(systemPrompt(context, conversation))
        (conversation.recent.filterNot { it.id == request.id } + request).forEach { message ->
            if (message.role == MessageRole.User.name) prompt.user(message.text) else prompt.assistant(message.text)
        }
        val staged = linkedMapOf<String, AgentChangeProposal>()
        val saved = conversation.groups.associateBy { it.id }
        val tree = TaskTree(snapshot.tasks)
        val savedCards = conversation.pending.filter { it.groupId != null }
        val rootOf = { id: String -> tree[id]?.let { tree.root(it).id } ?: id }

        fun propose(args: JsonObject, step: Int, index: Int): JsonObject {
            args.allowed("actions", "reason", "groupId", "revision")
            val actions = args.array("actions")
            val reason = args.required("reason").trim()
            val groupId = args.string("groupId")
            val revision = args.string("revision")
            if ((groupId == null) != (revision == null)) throw ModelFailure("修订方案须同时提供组 ID 和版本")
            if (actions.isEmpty() && groupId == null) throw ModelFailure("请为新方案提供至少一项动作")
            val pending = groupId?.let(staged::get)
            val previous = groupId?.let(saved::get)
            if (groupId != null && (pending?.version ?: previous?.version)?.revision != revision) {
                throw ModelFailure("找不到该版本的待确认方案")
            }
            val id = groupId ?: "${request.id}/proposal/$step/$index"
            val proposal = AgentChangeProposal.preview(
                snapshot, context.date, actions, ProposalVersion(id, "${request.id}/$step/$index"),
                if (pending != null) pending.replaces else previous?.version, reason,
            )
            val claimed = proposal.tasks.mapTo(hashSetOf(), ProposedTask::id)
            val conflicts = savedCards.filter { it.groupId != id && it.groupId !in staged && rootOf(it.taskId) in claimed }
            val stagedConflicts = staged.values.filter { it.version.id != id && it.tasks.any { task -> task.id in claimed } }
            if (conflicts.isNotEmpty() || stagedConflicts.isNotEmpty()) {
                return buildJsonObject {
                    put("ok", false)
                    put("reason", "这些任务已有待确认方案。请用原组 ID 和版本提交完整修订。")
                    put("groups", JsonArray(
                        conflicts.mapNotNull { saved[it.groupId]?.version }.distinct()
                            .plus(stagedConflicts.map { it.version }).map(::versionJson),
                    ))
                }
            }
            if (proposal.tasks.isNotEmpty() || groupId != null) staged[id] = proposal
            return buildJsonObject {
                put("ok", true)
                put("status", if (proposal.tasks.isEmpty()) "no_changes" else "pending_confirmation")
                if (proposal.tasks.isNotEmpty()) {
                    put("group", versionJson(proposal.version))
                    put("cards", JsonArray(proposal.tasks.map { task ->
                        buildJsonObject {
                            put("taskId", task.id)
                            put("title", task.title)
                            put("changes", task.changes)
                        }
                    }))
                }
            }
        }

        repeat(MaximumModelCalls) { step ->
            val answer = StringBuilder()
            val calls = mutableListOf<MessagePart.Tool.Call>()
            var stop: String? = null
            transport.stream(credentials, prompt.build(), tools, onRequest).collect { frame ->
                when (frame) {
                    is StreamFrame.TextDelta -> {
                        if (calls.isEmpty()) {
                            answer.append(frame.text)
                            onPreview(answer.toString())
                        }
                    }
                    is StreamFrame.ToolCallDelta -> onPreview("")
                    is StreamFrame.ToolCallComplete -> {
                        val id = frame.id?.takeIf(String::isNotBlank) ?: throw ModelFailure("工具调用缺少标识")
                        calls += MessagePart.Tool.Call(id, frame.name, frame.content)
                    }
                    is StreamFrame.End -> stop = frame.finishReason
                    else -> Unit
                }
            }
            if (calls.isEmpty()) {
                val text = answer.toString().trim()
                if (stop != "stop" || text.isBlank()) throw ModelFailure("模型没有返回完整回复")
                return PreparedTurn(text, proposals = staged.values.toList())
            }
            onPreview("")
            prompt.assistant(calls)
            for ((index, call) in calls.withIndex()) {
                val receipt = try {
                    val args = call.argsJson
                    when (call.tool) {
                        "findTasks" -> findTasks(snapshot, args, context.date)
                        "getTask" -> {
                            args.allowed("taskId")
                            val id = args.required("taskId")
                            val rootId = rootOf(id)
                            val details = readTask(snapshot, id, context.date)
                            val groups = savedCards.filter { rootOf(it.taskId) == rootId && it.groupId !in staged }
                                .mapNotNull { saved[it.groupId] }.distinctBy { it.id }.map { group ->
                                    groupJson(group.version, group.commands)
                                } + staged.values.filter { plan -> plan.tasks.any { it.id == rootId } }.map { plan ->
                                    groupJson(plan.version, plan.commands)
                                }
                            JsonObject(details + ("pendingGroups" to JsonArray(groups)))
                        }
                        "listArrangements" -> listArrangements(snapshot, context, args)
                        "readConversation" -> {
                            args.allowed("before", "limit")
                            val before = args.string("before") ?: conversation.recent.firstOrNull()?.id
                            val earlier = before?.let { readConversation(it, args.number("limit", 20).coerceIn(1, 40)) }.orEmpty()
                            JsonArray(earlier.map {
                                buildJsonObject {
                                    put("id", it.id)
                                    put("role", it.role.lowercase())
                                    put("text", it.text)
                                }
                            })
                        }
                        "calculateCapacity" -> calculate(snapshot, context.date, args)
                        "proposeChange" -> propose(args, step, index)
                        else -> error("未知工具")
                    }
                } catch (failure: InvalidTask) {
                    error(failure.error.name)
                } catch (failure: ModelFailure) {
                    error(failure.message.orEmpty())
                } catch (_: IllegalArgumentException) {
                    error("工具参数格式不正确")
                }
                prompt.toolResult(call.tool, receipt.toString(), call.id)
            }
        }
        throw ModelFailure("模型未能在本轮调用上限内完成回复")
    }

    private fun findTasks(snapshot: WorkspaceSnapshot, args: JsonObject, date: LocalDate): JsonObject {
        args.allowed("query", "status", "cursor")
        val query = args.string("query")?.trim().orEmpty()
        val status = args.string("status")
        if (status != null && status !in setOf("open", "completed")) throw ModelFailure("状态须为 open 或 completed")
        val repeat = RepeatPlan(snapshot.tasks, snapshot.repeatEvents, snapshot.arrangements, date)
        val matches = snapshot.tasks.asSequence().map(repeat::displayTask)
            .filter { it.title.contains(query, ignoreCase = true) && (status == null || it.done == (status == "completed")) }
            .sortedWith(compareByDescending<Task> { it.title.equals(query, ignoreCase = true) }.thenBy(Task::id)).toList()
        val offset = args.string("cursor")?.let { cursor ->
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

    private fun listArrangements(snapshot: WorkspaceSnapshot, context: AgentContext, args: JsonObject): JsonObject {
        args.allowed("from", "to", "status", "offset")
        val from = args.day("from") ?: throw ModelFailure("请提供起始日期")
        val to = args.day("to") ?: throw ModelFailure("请提供结束日期")
        if (to < from) throw ModelFailure("结束日期必须在起始日期之后")
        val status = args.string("status")
        if (status != null && status !in setOf("pending", "deferred", "completed")) throw ModelFailure("安排状态不支持")
        val repeat = RepeatPlan(snapshot.tasks, snapshot.repeatEvents, snapshot.arrangements, context.date)
        val tasks = snapshot.tasks.associateBy(Task::id)
        val displayedToday = repeat.displayedArrangements().filter { it.date == context.date }
        val effectivePending = context.pendingArrangements.mapTo(hashSetOf()) { it.taskId to it.date }
        val entries = (snapshot.arrangements + displayedToday).distinctBy { it.taskId to it.date }
            .filter { it.date in from..to || context.date in from..to && (it.taskId to it.date) in effectivePending }
            .sortedWith(compareBy(Arrangement::date, Arrangement::position, Arrangement::taskId))
            .mapNotNull { entry ->
                val task = tasks[entry.taskId] ?: return@mapNotNull null
                val state = when {
                    entry.deferred -> "deferred"
                    task.done || snapshot.repeatEvents.any { it.taskId == task.id && it.due == entry.date && it.progress == 4 } -> "completed"
                    repeat.status(task)?.skipped == true && entry.date == context.date -> "skipped"
                    else -> "pending"
                }
                if (status != null && status != state) return@mapNotNull null
                JsonObject(arrangementJson(entry, state) + mapOf(
                    "title" to JsonPrimitive(task.title), "parentId" to JsonPrimitive(task.parentId),
                    "carriedIntoToday" to JsonPrimitive(entry.date < context.date && (entry.taskId to entry.date) in effectivePending),
                ))
            }
        val offset = args.number("offset", 0).coerceAtLeast(0)
        return buildJsonObject {
            put("arrangements", JsonArray(entries.drop(offset).take(30)))
            if (offset < entries.size - 30) put("nextOffset", offset + 30)
        }
    }

    private fun readTask(snapshot: WorkspaceSnapshot, id: String, date: LocalDate): JsonObject {
        val tree = TaskTree(snapshot.tasks)
        val task = tree[id] ?: return error("找不到该任务")
        val root = tree.root(task)
        val repeat = RepeatPlan(snapshot.tasks, snapshot.repeatEvents, snapshot.arrangements, date)
        val displayed = repeat.displayTask(task)
        val steps = tree.descendants(task).map(repeat::displayTask)
        val subtree = TaskTree(listOf(displayed) + steps)
        val ancestorCompleted = tree.ancestorsOf(task).any { repeat.status(it)?.progress == 4 }
        val taskIds = steps.mapTo(hashSetOf(id), Task::id)
        val saved = snapshot.arrangements.filter { it.taskId in taskIds }
        val savedToday = saved.filter { it.date == date }.mapTo(hashSetOf(), Arrangement::taskId)
        val effectiveToday = repeat.displayedArrangements().filter { it.date == date && it.taskId in taskIds }
        val effectiveIds = effectiveToday.mapTo(hashSetOf(), Arrangement::taskId)
        val arrangements = saved + effectiveToday.filter { it.taskId !in savedToday }
        return buildJsonObject {
            put("task", taskJson(displayed, subtree.percent(displayed), completedOn = snapshot.ordinaryCompletedOn[id]))
            put("steps", JsonArray(steps.map { step ->
                val canAct = repeat.status(step)?.let { it.canAct && !ancestorCompleted && !subtree.hasCompletedAncestor(step) }
                taskJson(step, subtree.percent(step), canAct, snapshot.ordinaryCompletedOn[step.id])
            }))
            put("arrangements", JsonArray(arrangements.map { arrangement ->
                if (arrangement.date != date) return@map arrangementJson(arrangement)
                val item = requireNotNull(subtree[arrangement.taskId])
                val status = repeat.status(item)
                val active = item.id in effectiveIds
                val todayState = when {
                    status?.skipped == true -> "skipped"
                    !active && status?.stopped == true -> "stopped"
                    !active -> "unavailable"
                    item.done -> "completed"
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
            repeat.status(task)?.let {
                put("dueDate", it.due?.toString())
                put("nextDue", it.nextDue?.toString())
                put("canAct", it.canAct && !ancestorCompleted)
                put("stopped", it.stopped)
                put("ended", it.ended)
                put("skipped", it.skipped)
                val completed = repeat.completed(it.rootId)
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

    private fun calculate(snapshot: WorkspaceSnapshot, date: LocalDate, args: JsonObject): JsonObject {
        args.allowed("availableMinutes", "tasks")
        val available = args.minutes("availableMinutes")
        if (args["tasks"] !is JsonArray) throw ModelFailure("请提供任务估时列表")
        val byId = snapshot.tasks.associateBy(Task::id)
        val repeat = RepeatPlan(snapshot.tasks, snapshot.repeatEvents, snapshot.arrangements, date)
        val tree = TaskTree(snapshot.tasks)
        val estimates = args.array("tasks").map { input ->
            input.allowed("taskId", "minutes", "includesSteps")
            val task = byId[input.required("taskId")] ?: throw ModelFailure("估时引用了不存在的任务")
            val minutes = input.minutes("minutes")
            val includesSteps = when (input["includesSteps"]) {
                null, JsonPrimitive(true) -> true
                JsonPrimitive(false) -> false
                else -> throw ModelFailure("includesSteps 需要布尔值")
            }
            Estimate(task, minutes, includesSteps)
        }
        if (estimates.distinctBy { it.task.id }.size != estimates.size) throw ModelFailure("每项任务只提交一次估时")
        val open = estimates.filterNot { repeat.displayTask(it.task).done }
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

    private fun JsonObject.minutes(key: String): Int =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it >= 0 }
            ?: throw ModelFailure("字段 $key 需要非负整数分钟数")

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

    private fun systemPrompt(context: AgentContext, conversation: AgentConversationContext) = buildString {
        appendLine("你是 pace 的任务与计划助手。用自然语言和用户聊天，按需查询任务、安排或本会话原话，再自行组织下一步。")
        appendLine("用户可以决定怎么做，也可以委托你设计方案。变更工作区时用 proposeChange 给出完整的待确认方案；明确指令也需确认。按工具回执表达结果。")
        appendLine("区分预计日期、执行安排、应做轮次和实际完成。相对日期按本轮设备时间解释。不要从步骤完成推断父任务已完成。")
        appendLine("同一顶层任务的改动合成终态。需要一起确认的改动用同一次提案，独立建议可分别提交。修订已有组时先用 getTask 看原方案。")
        appendLine(context.text())
        if (conversation.hasEarlierMessages) appendLine("本会话有更早的原话，可用 readConversation 查询。")
        if (conversation.pending.isNotEmpty()) {
            appendLine("当前会话待确认")
            conversation.pending.forEach { appendLine("${it.taskTitle} (任务 ${it.taskId})\n${it.scope}") }
        }
        if (conversation.decided.isNotEmpty()) {
            appendLine("近期处理结果")
            conversation.decided.forEach { appendLine(it.contextResult()) }
        }
    }

    private fun error(message: String) = buildJsonObject {
        put("ok", false)
        put("reason", message)
    }

    private fun JsonObject.number(key: String, default: Int) =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: default

    private val tools = listOf(
        tool("findTasks", "按名称、状态筛选任务和步骤。支持分页；省略查询查看工作区。", """{"query":{"type":"string"},"status":{"type":"string","enum":["open","completed"]},"cursor":{"type":"string"}}"""),
        tool("getTask", "按任务或步骤 ID 读取详情、安排、重复轮次和本会话已有的待确认方案。", """{"taskId":{"type":"string"}}""", "taskId"),
        tool("listArrangements", "按本地日历起止日期读取安排。涵盖跨天待推进的原日期和执行范围。", """{"from":{"type":"string","format":"date"},"to":{"type":"string","format":"date"},"status":{"type":"string","enum":["pending","deferred","completed"]},"offset":{"type":"integer","minimum":0}}""", "from", "to"),
        tool("readConversation", "按消息 ID 向前阅读当前会话。省略 before 从最近窗口之前开始。", """{"before":{"type":"string"},"limit":{"type":"integer","minimum":1,"maximum":40}}"""),
        tool("calculateCapacity", "计算可用时间、总估时和缺口。父任务估时已包含子步骤时由工具去重。", """{"availableMinutes":{"type":"integer","minimum":0},"tasks":{"type":"array","items":{"type":"object","properties":{"taskId":{"type":"string"},"minutes":{"type":"integer","minimum":0},"includesSteps":{"type":"boolean"}},"required":["taskId","minutes"]}}}""", "availableMinutes", "tasks"),
        tool(
            "proposeChange",
            """
            提交一个待用户确认的完整方案，所含动作一起执行，可以涉及多个任务。每个顶层任务自动汇成一张卡。
            actions 按顺序预演；修订传 groupId 与 revision，actions 提交该组的完整新方案。
            createTask: title, patch:{description,startDate,expectedDate}, rule, ref；同组后续可以用 ref 作为 taskId。
            adjustTask: taskId, patch:{title,description,startDate,expectedDate}, arrangements:[{fromDate,target:{date,scope}}]；target:null 取消。
            split: taskId, steps:[{title,description,ref,todayScope}]。需要替换当前任务今日安排时传 replaceToday:true，且只有一个步骤带 todayScope。
            updateArrangement: taskId, fromDate, toTaskId, scope；把安排交给原任务下的步骤。
            setTaskDone: taskId, done。deleteTask: taskId, includeChildren。
            updateRecurrence: taskId, rule:{frequency,weekdays,start,end}，frequency 为 daily/weekly/range，weekdays 为 1–7。
            stopRecurrence / resumeRecurrence: taskId。setOccurrenceDone: taskId,dueDate,done。skipOccurrence / restoreOccurrence: taskId,dueDate。
            组合场景可先创建、再使用临时 ref 新增步骤或排期。工具回执为待确认，用户确认后才写入。
            """.trimIndent(),
            """{"actions":{"type":"array","items":{"type":"object","properties":{"type":{"type":"string"}},"required":["type"],"additionalProperties":true}},"reason":{"type":"string"},"groupId":{"type":"string"},"revision":{"type":"string"}}""",
            "actions", "reason",
        ),
    )

    private fun tool(name: String, description: String, properties: String, vararg required: String) =
        AgentTool(name, description, buildJsonObject {
            put("type", "object")
            put("properties", Json.parseToJsonElement(properties))
            put("required", JsonArray(required.map(::JsonPrimitive)))
            put("additionalProperties", false)
        })
}
