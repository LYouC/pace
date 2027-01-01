package com.pace.app.feature.task.agent

import com.pace.app.core.model.ModelFailure
import com.pace.app.feature.task.domain.Importance
import com.pace.app.feature.task.domain.InvalidTask
import com.pace.app.feature.task.domain.Reminder
import com.pace.app.feature.task.domain.RepeatAction
import com.pace.app.feature.task.domain.RepeatFrequency
import com.pace.app.feature.task.domain.RepeatRule
import com.pace.app.feature.task.domain.Task
import com.pace.app.feature.task.domain.TaskEdit
import com.pace.app.feature.task.domain.TaskError
import com.pace.app.feature.task.domain.WorkspaceDraft
import com.pace.app.feature.task.domain.reminderShift
import com.pace.app.feature.task.domain.shiftBy
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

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

internal object AgentCommands {
    fun decodeActions(text: String): List<JsonObject> {
        val array = Json.parseToJsonElement(text) as? JsonArray ?: throw ModelFailure("方案动作应为列表")
        return array.map { it as? JsonObject ?: throw ModelFailure("方案动作应为对象") }
    }

    fun apply(
        snapshot: WorkspaceDraft,
        actions: List<JsonObject>,
        date: LocalDate,
        currentDate: LocalDate,
        seed: String = UUID.randomUUID().toString(),
    ): WorkspaceDraft {
        var current = snapshot
        val created = mutableMapOf<String, String>()
        for ((index, action) in actions.withIndex()) {
            val type = action.required("type")
            if (type == "createTask") {
                action.allowed("type", "title", "patch", "rule", "ref")
                val id = stableId("$seed/create/${action.string("ref") ?: index}")
                val patch = action.obj("patch")
                patch?.allowed("description", "startDate", "expectedDate", "importance", "showProgress")
                val rule = action.obj("rule")?.toRule()
                if (rule != null && date != currentDate) throw InvalidTask(TaskError.DateChanged)
                validateExpectedDates(patch, rule == null)
                current = current.edit(
                    TaskEdit(
                        null, action.required("title"), patch?.string("description").orEmpty(), patch?.importance(),
                        patch?.day("startDate"), patch?.day("expectedDate"), emptyList(),
                        newTaskId = id, showProgress = patch?.showProgress(false) ?: false, repeatRule = rule,
                    ),
                    currentDate,
                )
                if ("ref" in action) {
                    val ref = action.required("ref")
                    if (ref in created || current.task(ref) != null) {
                        throw ModelFailure("新建任务的临时引用须唯一，且不能使用已有任务 ID")
                    }
                    created[ref] = id
                }
                continue
            }
            val target = action.required("taskId").let { created[it] ?: it }
            val task = current.task(target) ?: throw InvalidTask(TaskError.Missing)
            val root = current.root(task)
            val repeated = root.repeatSchedule != null
            current = when (type) {
                "addReminder", "updateReminder", "removeReminder" ->
                    changeReminder(current, task, action, type, currentDate, "$seed/reminder/$index")
                "adjustTask" -> adjust(current, task, action, currentDate, repeated)
                "split" -> {
                    val stepSeed = "$seed/split/$index"
                    val next = split(current, task, action, currentDate, stepSeed)
                    action.array("steps").forEachIndexed { stepIndex, step ->
                        val ref = step.string("ref") ?: return@forEachIndexed
                        if (ref.isBlank() || ref in created || next.task(ref) != null) {
                            throw ModelFailure("新步骤的临时引用须唯一，且不能使用已有任务 ID")
                        }
                        created[ref] = stableId("$stepSeed/$stepIndex")
                    }
                    next
                }
                "setTaskDone" -> {
                    action.allowed("type", "taskId", "done")
                    if (repeated) throw InvalidTask(TaskError.RepeatUnavailable)
                    current.updateProgress(task.reference, if (action.bool("done")) 4 else 0, null, currentDate, completion = true)
                }
                "updateRecurrence" -> {
                    action.allowed("type", "taskId", "rule")
                    val rule = recurrenceRule(action)
                    if (task.parentId != null) throw InvalidTask(TaskError.RepeatUnavailable)
                    if (date != currentDate) throw InvalidTask(TaskError.DateChanged)
                    if (task.repeatSchedule?.rule == rule) current else current.edit(task.edit(rule = rule), currentDate)
                }
                "stopRecurrence", "resumeRecurrence" -> {
                    action.allowed("type", "taskId")
                    current.changeRepeat(
                        task.reference, date, currentDate,
                        if (type == "stopRecurrence") RepeatAction.Stop else RepeatAction.Resume,
                    )
                }
                "deleteTask" -> {
                    action.allowed("type", "taskId", "includeChildren")
                    val includeChildren = "includeChildren" in action && action.bool("includeChildren")
                    if (current.hasSteps(task) && !includeChildren) {
                        throw ModelFailure("删除范围需要明确包含下级步骤")
                    }
                    current.delete(task.reference, currentDate)
                }
                "setOccurrenceDone" -> {
                    action.allowed("type", "taskId", "dueDate", "done")
                    val due = action.day("dueDate") ?: throw ModelFailure("请提供应做日期")
                    current.updateProgress(task.reference, if (action.bool("done")) 4 else 0, due, currentDate, completion = true)
                }
                "skipOccurrence", "restoreOccurrence" -> {
                    action.allowed("type", "taskId", "dueDate")
                    val due = action.day("dueDate") ?: throw ModelFailure("请提供应做日期")
                    current.changeRepeat(
                        task.reference, due, currentDate,
                        if (type == "skipOccurrence") RepeatAction.Skip else RepeatAction.UndoSkip,
                    )
                }
                else -> throw ModelFailure("该动作不在工具协议中")
            }
        }
        return current
    }

    private fun changeReminder(
        draft: WorkspaceDraft, task: Task, action: JsonObject, type: String, today: LocalDate, seed: String,
    ): WorkspaceDraft {
        if (task.parentId != null) throw ModelFailure("提醒只能设置在顶层任务上")
        val adding = type == "addReminder"
        val removing = type == "removeReminder"
        when {
            adding -> action.allowed("type", "taskId", "date", "time")
            removing -> action.allowed("type", "taskId", "reminderId", "dueDate")
            else -> action.allowed("type", "taskId", "reminderId", "date", "time", "dueDate")
        }
        val previous = if (adding) null else {
            val id = action.required("reminderId")
            task.reminders.singleOrNull { it.id == id } ?: throw ModelFailure("找不到该提醒，请用 getTask 核对")
        }
        val single = if ("dueDate" in action) action.day("dueDate") ?: throw ModelFailure("请指定应做日") else null
        if (single != null && task.repeatSchedule == null) throw ModelFailure("仅重复提醒可以指定应做日")
        if (task.repeatSchedule != null && "date" in action) throw ModelFailure("重复提醒沿用应做日，单轮调整用 dueDate")
        val time = if (removing) null else {
            val value = action.required("time")
            if (!value.matches(Regex("[0-9]{2}:[0-9]{2}"))) throw ModelFailure("时间格式为 HH:mm")
            try { LocalTime.parse(value) } catch (_: java.time.DateTimeException) { throw ModelFailure("时间无效") }
        }
        val next = when {
            single != null -> requireNotNull(previous).onDay(single, time)
            removing -> null
            else -> {
                val day = if (task.repeatSchedule != null) null else
                    action.day("date") ?: previous?.date ?: throw ModelFailure("请指定提醒日期")
                previous?.copy(date = day, time = requireNotNull(time)) ?: Reminder(stableId(seed), day, requireNotNull(time))
            }
        }
        val rules = task.reminders.filterNot { it.id == previous?.id } + listOfNotNull(next)
        return draft.edit(task.edit().copy(reminders = rules), today)
    }

    private fun adjust(
        snapshot: WorkspaceDraft, task: Task, action: JsonObject, today: LocalDate, repeated: Boolean,
    ): WorkspaceDraft {
        action.allowed("type", "taskId", "patch", "arrangements", "shiftReminders")
        val patch = action.obj("patch")
        patch?.allowed("title", "description", "startDate", "expectedDate", "importance", "showProgress")
        validateExpectedDates(patch, task.parentId == null && !repeated)
        if (patch?.containsKey("showProgress") == true && (task.parentId != null || snapshot.hasSteps(task))) {
            throw ModelFailure("showProgress 只能设置在没有步骤的顶层任务上，带步骤的任务会显示汇总进度")
        }
        val updated = patch?.let {
            task.edit(
                title = if ("title" in patch) patch.required("title").trim() else task.title,
                description = if ("description" in patch) patch.string("description").orEmpty() else task.description,
                start = if ("startDate" in patch) patch.day("startDate") else task.expectedStart,
                end = if ("expectedDate" in patch) patch.day("expectedDate") else task.expectedEnd,
            ).copy(
                importance = if ("importance" in patch) patch.importance() else task.importance,
                showProgress = patch.showProgress(task.showProgress),
            )
        }
        val changed = if (updated != null && (updated.title != task.title || updated.description != task.description ||
                    updated.expectedStart != task.expectedStart || updated.expectedEnd != task.expectedEnd ||
                    updated.importance != task.importance || updated.showProgress != task.showProgress)) {
            val shift = reminderShift(task, updated.expectedStart, updated.expectedEnd)
            val hasFuture = task.reminders.any { it.futureOnce(snapshot.now) }
            if (shift != 0L && hasFuture && "shiftReminders" !in action) {
                throw ModelFailure("有未来提醒，需明确 shiftReminders 是否同步移动")
            }
            val move = "shiftReminders" in action && action.bool("shiftReminders")
            snapshot.edit(if (move) updated.copy(reminders = task.reminders.shiftBy(shift, snapshot.now)) else updated, today)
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
            current.schedule(requireNotNull(current.task(task.id)).reference, from, to, scope, today)
        }
    }

    private fun JsonObject.importance(): Importance? = string("importance")?.let { value ->
        Importance.entries.firstOrNull { it.name == value }
            ?: throw ModelFailure("字段 importance 需要 Critical、High、Normal、Optional 或 null")
    }

    private fun JsonObject.showProgress(default: Boolean): Boolean =
        if ("showProgress" in this) bool("showProgress") else default

    private fun validateExpectedDates(patch: JsonObject?, canSetExpectedDates: Boolean) {
        if (!canSetExpectedDates && patch?.keys.orEmpty().any { it == "startDate" || it == "expectedDate" }) {
            throw ModelFailure("预计起止日期只能设置在一次性顶层任务上")
        }
    }

    private fun split(
        snapshot: WorkspaceDraft, task: Task, action: JsonObject, today: LocalDate, seed: String,
    ): WorkspaceDraft {
        action.allowed("type", "taskId", "steps")
        val steps = action.array("steps")
        if (steps.isEmpty()) throw ModelFailure("至少提供一个步骤")
        val names = steps.map {
            it.allowed("title", "description", "ref")
            it.required("title")
        }
        val ids = names.indices.map { stableId("$seed/$it") }
        val descriptions = ids.zip(steps).associate { (id, step) -> id to step.string("description").orEmpty() }
        return snapshot.edit(task.edit(steps = names).copy(stepIds = ids), today, descriptions)
    }

    private fun stableId(seed: String): String = UUID.nameUUIDFromBytes(seed.encodeToByteArray()).toString()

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
