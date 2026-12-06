package com.pace.app.agent

import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.data.changeToday
import com.pace.app.data.changeRepeat
import com.pace.app.data.delete
import com.pace.app.data.edit
import com.pace.app.data.updateProgress
import com.pace.app.domain.Arrangement
import com.pace.app.domain.InvalidTask
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.Task
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskTree
import com.pace.app.domain.TodayAction
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal fun JsonObject.string(key: String): String? = when (val value = this[key]) {
    null, JsonNull -> null
    else -> (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        ?: throw ModelFailure("字段 $key 需要文本")
}
internal fun JsonObject.required(key: String): String = string(key)?.takeIf { it.isNotBlank() }
    ?: throw ModelFailure("字段 $key 需要有效文本")
internal fun JsonObject.obj(key: String): JsonObject? = when (val value = this[key]) {
    null, JsonNull -> null
    is JsonObject -> value
    else -> throw ModelFailure("字段 $key 需要对象")
}
internal fun JsonObject.array(key: String): List<JsonObject> = when (val value = this[key]) {
    null -> emptyList()
    is JsonArray -> value.map { it as? JsonObject ?: throw ModelFailure("字段 $key 需要对象列表") }
    else -> throw ModelFailure("字段 $key 需要对象列表")
}
internal fun JsonObject.day(key: String): LocalDate? {
    val value = this[key]
    if (value == null || value == JsonNull) return null
    return try { LocalDate.parse(required(key)) } catch (_: java.time.DateTimeException) {
        throw ModelFailure("字段 $key 需要 YYYY-MM-DD 日期")
    }
}
private fun JsonObject.bool(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: throw ModelFailure("字段 $key 需要布尔值")

internal fun JsonObject.allowed(vararg names: String) {
    if (keys.any { it !in names }) throw ModelFailure("动作包含不支持的字段")
}

internal data class StepsOnlyResult(
    val snapshot: WorkspaceSnapshot,
    val added: List<Task>,
    val remaining: List<JsonObject>,
)

internal object AgentCommands {
    val actionNames = listOf(
        "createTask", "adjustTask", "split", "updateArrangement", "setTaskDone",
        "updateRecurrence", "stopRecurrence", "resumeRecurrence", "deleteRecurringTask",
        "setOccurrenceDone", "skipOccurrence", "restoreOccurrence",
    )

    fun decodeActions(text: String): List<JsonObject> {
        val array = Json.parseToJsonElement(text) as? JsonArray ?: throw ModelFailure("方案动作应为列表")
        return array.map { it as? JsonObject ?: throw ModelFailure("方案动作应为对象") }
    }

    fun applyGuarded(
        snapshot: WorkspaceSnapshot, actions: List<JsonObject>, date: LocalDate,
        today: LocalDate, expectedGuard: String, seed: String,
    ): WorkspaceSnapshot {
        val candidate = apply(snapshot, actions, date, today, seed)
        if (guard(snapshot, actions, date) != expectedGuard) throw InvalidTask(TaskError.Changed)
        return candidate
    }

    fun previewCardAcceptance(
        snapshot: WorkspaceSnapshot, decision: CardDecision, today: LocalDate,
    ): CardAcceptancePreview {
        val card = decision.card
        val actions = decodeActions(card.commands)
        val date = LocalDate.parse(card.date)
        val guard = card.guard
        return if (decision.stepsOnly) {
            val split = acceptStepsOnly(snapshot, actions, date, today, guard, card.id)
            CardAcceptancePreview(split.snapshot, PartialDecisionReceipt(card.id, split.added.map(Task::title), split.remaining.size))
        } else {
            CardAcceptancePreview(applyGuarded(snapshot, actions, date, today, guard, card.id))
        }
    }

    fun acceptStepsOnly(
        snapshot: WorkspaceSnapshot, actions: List<JsonObject>, date: LocalDate,
        today: LocalDate, expectedGuard: String, seed: String,
    ): StepsOnlyResult {
        val splits = actions.filter(::isSplit)
        if (splits.isEmpty()) throw ModelFailure("所选方案没有可独立接受的拆分")
        if (guard(snapshot, actions, date) != expectedGuard) throw InvalidTask(TaskError.Changed)
        val stripped = splits.map { action ->
            val steps = action.array("steps").map { JsonObject(it - "todayScope") }
            JsonObject((action - "replaceToday") + ("steps" to JsonArray(steps)))
        }
        val next = apply(snapshot, stripped, date, today, seed)
        val previousIds = snapshot.tasks.mapTo(hashSetOf(), Task::id)
        val added = next.tasks.filterNot { it.id in previousIds }
        val newSteps = added.iterator()
        val remaining = actions.flatMap { action ->
            if (!isSplit(action)) listOf(action)
            else action.array("steps").mapNotNull { step ->
                val child = newSteps.next()
                val scope = step.string("todayScope")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                buildJsonObject {
                    put("mode", "proposal")
                    if (action["replaceToday"] == JsonPrimitive(true)) {
                        put("type", "updateArrangement")
                        put("taskId", action.required("taskId"))
                        put("fromDate", date.toString())
                        put("toTaskId", child.id)
                        put("scope", scope)
                    } else {
                        put("type", "adjustTask")
                        put("taskId", child.id)
                        put("arrangements", JsonArray(listOf(buildJsonObject {
                            put("target", buildJsonObject {
                                put("date", date.toString())
                                put("scope", scope)
                            })
                        })))
                    }
                }
            }
        }
        return StepsOnlyResult(next, added, remaining)
    }

    private fun isSplit(action: JsonObject): Boolean = action.string("type") == "split"

    fun apply(
        snapshot: WorkspaceSnapshot,
        actions: List<JsonObject>,
        date: LocalDate,
        currentDate: LocalDate,
        seed: String = UUID.randomUUID().toString(),
    ): WorkspaceSnapshot = preview(snapshot, actions, date, currentDate, seed).snapshot

    data class ActionResult(val type: String, val taskId: String, val changed: Boolean)

    data class Preview(
        val snapshot: WorkspaceSnapshot,
        val createdTaskIdsByRef: Map<String, String>,
        val results: List<ActionResult>,
    )

    fun preview(
        snapshot: WorkspaceSnapshot,
        actions: List<JsonObject>,
        date: LocalDate,
        currentDate: LocalDate,
        seed: String,
    ): Preview {
        var current = snapshot
        val created = mutableMapOf<String, String>()
        val results = mutableListOf<ActionResult>()
        for ((index, action) in actions.withIndex()) {
            val type = action.required("type")
            if (type == "createTask") {
                action.allowed("type", "mode", "title", "patch", "rule", "ref", "reason")
                val id = stableId("$seed/create/$index")
                val patch = action.obj("patch")
                patch?.allowed("description", "startDate", "expectedDate")
                val rule = action.obj("rule")?.toRule()
                validateExpectedDates(patch, rule == null)
                current = current.edit(
                    TaskEdit(
                        null, action.required("title"), patch?.string("description").orEmpty(), null,
                        patch?.day("startDate"), patch?.day("expectedDate"), emptyList(),
                        newTaskId = id, repeatRule = rule,
                    ),
                    currentDate,
                )
                if ("ref" in action) {
                    val ref = action.required("ref")
                    if (ref in created || current.tasks.any { it.id == ref }) {
                        throw ModelFailure("新建任务的临时引用须唯一，且不能使用已有任务 ID")
                    }
                    created[ref] = id
                }
                results += ActionResult(type, id, changed = true)
                continue
            }
            val target = action.required("taskId").let { created[it] ?: it }
            val task = current.tasks.firstOrNull { it.id == target } ?: throw InvalidTask(TaskError.Missing)
            val root = TaskTree(current.tasks).root(task)
            val repeated = root.repeatSchedule != null
            val before = current
            current = when (type) {
                "adjustTask" -> adjust(current, task, action, currentDate, repeated)
                "split" -> split(current, task, action, date, currentDate, repeated, "$seed/split/$index")
                "updateArrangement" -> transfer(current, task, action)
                "setTaskDone" -> {
                    action.allowed("type", "mode", "taskId", "done", "reason")
                    if (repeated) throw InvalidTask(TaskError.RepeatUnavailable)
                    current.updateProgress(task.reference, if (action.bool("done")) 4 else 0, null, currentDate, completion = true)
                }
                "updateRecurrence" -> {
                    action.allowed("type", "mode", "taskId", "rule", "reason")
                    val rule = recurrenceRule(action)
                    if (task.parentId != null) throw InvalidTask(TaskError.RepeatUnavailable)
                    if (date != currentDate) throw InvalidTask(TaskError.DateChanged)
                    if (task.repeatSchedule?.rule == rule) current else current.edit(task.edit(rule = rule), currentDate)
                }
                "stopRecurrence", "resumeRecurrence" -> {
                    action.allowed("type", "mode", "taskId", "reason")
                    current.changeRepeat(
                        task.reference, date, currentDate,
                        if (type == "stopRecurrence") RepeatAction.Stop else RepeatAction.Resume,
                    )
                }
                "deleteRecurringTask" -> {
                    action.allowed("type", "mode", "taskId", "includeChildren", "reason")
                    if (!repeated) throw InvalidTask(TaskError.RepeatUnavailable)
                    val includeChildren = "includeChildren" in action && action.bool("includeChildren")
                    if (TaskTree(current.tasks).hasSteps(task) && !includeChildren) {
                        throw ModelFailure("删除范围需要明确包含下级步骤")
                    }
                    current.delete(task.reference, currentDate)
                }
                "setOccurrenceDone" -> {
                    action.allowed("type", "mode", "taskId", "dueDate", "done", "reason")
                    val due = action.day("dueDate") ?: throw ModelFailure("请提供应做日期")
                    current.updateProgress(task.reference, if (action.bool("done")) 4 else 0, due, currentDate, completion = true)
                }
                "skipOccurrence", "restoreOccurrence" -> {
                    action.allowed("type", "mode", "taskId", "dueDate", "reason")
                    val due = action.day("dueDate") ?: throw ModelFailure("请提供应做日期")
                    current.changeRepeat(
                        task.reference, due, currentDate,
                        if (type == "skipOccurrence") RepeatAction.Skip else RepeatAction.UndoSkip,
                    )
                }
                else -> throw ModelFailure("该动作不在工具协议中")
            }
            results += ActionResult(type, task.id, changed = current != before)
        }
        return Preview(current, created, results)
    }

    fun guard(snapshot: WorkspaceSnapshot, actions: List<JsonObject>, operationDate: LocalDate): String {
        val tree = TaskTree(snapshot.tasks)
        val ids = actions.flatMap { listOfNotNull(it.string("taskId"), it.string("toTaskId")) }.toSet()
        val tasks = snapshot.tasks.filter { it.id in ids }
        val related = tasks.flatMap { listOf(it) + tree.descendants(it) + tree.ancestorsOf(it).toList() }.distinctBy(Task::id)
        val relatedIds = related.mapTo(hashSetOf(), Task::id)
        val dates = actions.flatMap { action ->
            listOfNotNull(action.day("dueDate"), action.day("fromDate")) + action.array("arrangements").flatMap {
                listOfNotNull(it.day("fromDate"), it.obj("target")?.day("date"))
            }
        }.toSet() + operationDate
        val plain = buildString {
            related.sortedBy(Task::id).forEach { appendLine(it) }
            snapshot.arrangements.filter { it.taskId in relatedIds && it.date in dates }
                .sortedWith(compareBy(Arrangement::date, Arrangement::taskId)).forEach {
                    appendLine(listOf(it.date, it.taskId, it.scope, it.deferred))
                }
            snapshot.repeatEvents.filter { it.taskId in relatedIds && it.due in dates }
                .sortedWith(compareBy({ it.due }, { it.taskId })).forEach { appendLine(it) }
        }
        return MessageDigest.getInstance("SHA-256").digest(plain.encodeToByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun adjust(
        snapshot: WorkspaceSnapshot, task: Task, action: JsonObject, today: LocalDate, repeated: Boolean,
    ): WorkspaceSnapshot {
        action.allowed("type", "mode", "taskId", "patch", "arrangements", "reason")
        val patch = action.obj("patch")
        patch?.allowed("title", "description", "startDate", "expectedDate")
        validateExpectedDates(patch, task.parentId == null && !repeated)
        val updated = patch?.let {
            task.edit(
                title = if ("title" in patch) patch.required("title").trim() else task.title,
                description = if ("description" in patch) patch.string("description").orEmpty() else task.description,
                start = if ("startDate" in patch) patch.day("startDate") else task.expectedStart,
                end = if ("expectedDate" in patch) patch.day("expectedDate") else task.expectedEnd,
            )
        }
        val changed = if (updated != null && (updated.title != task.title || updated.description != task.description ||
                    updated.expectedStart != task.expectedStart || updated.expectedEnd != task.expectedEnd)) {
            snapshot.edit(updated, today)
        } else snapshot
        return action.array("arrangements").fold(changed) { current, edit ->
            edit.allowed("fromDate", "target")
            if ("target" !in edit) throw ModelFailure("安排动作需要 target")
            val from = edit.day("fromDate")
            val entry = edit.obj("target")
            entry?.allowed("date", "scope")
            if (entry == null && repeated && task.parentId == null) {
                throw ModelFailure("跳过顶层重复任务的当天安排请使用 skipOccurrence")
            }
            val to = entry?.let { it.day("date") ?: throw ModelFailure("请提供目标安排日期") }
            val scope = entry?.string("scope")
            if (from == null && to == today && repeated) {
                val savedTask = current.tasks.first { it.id == task.id }
                queueRepeatStep(current, savedTask, today, scope)
            } else {
                place(current, task.id, from, task.id, to, scope)
            }
        }
    }

    private fun validateExpectedDates(patch: JsonObject?, canSetExpectedDates: Boolean) {
        if (!canSetExpectedDates && patch?.keys.orEmpty().any { it == "startDate" || it == "expectedDate" }) {
            throw ModelFailure("预计起止日期只能设置在一次性顶层任务上")
        }
    }

    private fun split(
        snapshot: WorkspaceSnapshot, task: Task, action: JsonObject,
        date: LocalDate, today: LocalDate, repeated: Boolean, seed: String,
    ): WorkspaceSnapshot {
        action.allowed("type", "mode", "taskId", "steps", "reason", "replaceToday")
        val steps = action.array("steps")
        if (steps.isEmpty()) throw ModelFailure("至少提供一个步骤")
        val replacesToday = "replaceToday" in action && action.bool("replaceToday")
        if (replacesToday && (repeated || steps.count { !it.string("todayScope").isNullOrBlank() } != 1)) {
            throw ModelFailure("替换今日安排需指定一个有今日范围的一次性步骤")
        }
        val names = steps.map {
            it.allowed("title", "description", "todayScope")
            it.required("title")
        }
        val oldIds = snapshot.tasks.mapTo(hashSetOf(), Task::id)
        var changed = snapshot.edit(task.edit(steps = names).copy(stepIds = names.indices.map { stableId("$seed/$it") }), today)
        val added = changed.tasks.filter { it.id !in oldIds }
        val descriptions = added.zip(steps).associate { (child, step) -> child.id to step.string("description").orEmpty() }
        changed = changed.copy(tasks = changed.tasks.map {
            descriptions[it.id]?.let { description -> it.copy(description = description) } ?: it
        })
        return added.zip(steps).fold(changed) { current, (child, spec) ->
            val scope = spec.string("todayScope")
            when {
                scope.isNullOrBlank() -> current
                replacesToday -> place(current, task.id, date, child.id, date, scope)
                !repeated -> place(current, child.id, null, child.id, date, scope)
                else -> {
                    if (date != today) throw InvalidTask(TaskError.DateChanged)
                    queueRepeatStep(current, child, today, scope)
                }
            }
        }
    }

    private fun stableId(seed: String): String = UUID.nameUUIDFromBytes(seed.encodeToByteArray()).toString()

    private fun queueRepeatStep(snapshot: WorkspaceSnapshot, task: Task, date: LocalDate, scope: String?): WorkspaceSnapshot {
        val enqueued = snapshot.changeToday(task.reference, date, date, TodayAction.Enqueue)
        if (scope.isNullOrBlank()) return enqueued
        return enqueued.copy(arrangements = enqueued.arrangements.map {
            if (it.taskId == task.id && it.date == date) it.copy(scope = scope) else it
        })
    }

    private fun transfer(snapshot: WorkspaceSnapshot, task: Task, action: JsonObject): WorkspaceSnapshot {
        action.allowed("type", "mode", "taskId", "fromDate", "toTaskId", "scope", "reason")
        val date = action.day("fromDate") ?: throw ModelFailure("请提供原安排日期")
        val child = action.required("toTaskId")
        if (TaskTree(snapshot.tasks).descendants(task).none { it.id == child }) {
            throw ModelFailure("承接任务须属于原任务的步骤")
        }
        return place(snapshot, task.id, date, child, date, action.string("scope"))
    }

    private fun place(
        snapshot: WorkspaceSnapshot, fromId: String, fromDate: LocalDate?, toId: String, toDate: LocalDate?, scope: String?,
    ): WorkspaceSnapshot {
        val source = fromDate?.let { date ->
            snapshot.arrangements.firstOrNull { it.taskId == fromId && it.date == date }
                ?: throw InvalidTask(TaskError.ArrangementSourceMissing)
        }
        if (toDate == null) {
            if (source == null) throw InvalidTask(TaskError.ArrangementUnavailable)
            return snapshot.copy(arrangements = snapshot.arrangements - source)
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
            if (source.scope == text) return snapshot
            return snapshot.copy(arrangements = snapshot.arrangements.map {
                if (it == source) source.copy(scope = text) else it
            })
        }
        val position = source?.position?.takeIf { fromDate == toDate }
            ?: ((snapshot.arrangements.filter { it.date == toDate }.maxOfOrNull(Arrangement::position) ?: -1) + 1)
        val entry = Arrangement(toDate, toId, position, text, focused = fromDate == toDate && source?.focused == true)
        return snapshot.copy(arrangements = snapshot.arrangements.filterNot { it == source || it == existing } + entry)
    }

    private fun Task.edit(
        title: String = this.title, description: String = this.description, start: LocalDate? = expectedStart,
        end: LocalDate? = expectedEnd, steps: List<String> = emptyList(), rule: RepeatRule? = repeatSchedule?.rule,
    ) = TaskEdit(reference, title, description, importance, start, end, steps, showProgress = showProgress, weight = weight, repeatRule = rule)

    fun recurrenceRule(action: JsonObject): RepeatRule =
        action.obj("rule")?.toRule() ?: throw ModelFailure("请提供重复规则")

    private fun JsonObject.toRule(): RepeatRule {
        allowed("frequency", "weekdays", "start", "end")
        return when (required("frequency")) {
            "daily" -> RepeatRule(RepeatFrequency.Daily)
            "weekly" -> {
                val weekdays = this["weekdays"] as? JsonArray ?: throw ModelFailure("字段 weekdays 需要星期列表")
                val days = weekdays.map {
                    val number = (it as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toIntOrNull()
                    if (number == null || number !in 1..7) throw ModelFailure("字段 weekdays 需要 1 至 7 的整数")
                    DayOfWeek.of(number)
                }.toSet()
                RepeatRule(RepeatFrequency.Weekly, days)
            }
            "range" -> RepeatRule(RepeatFrequency.DateRange, start = day("start"), end = day("end"))
            else -> throw ModelFailure("未知重复规则")
        }
    }
}
