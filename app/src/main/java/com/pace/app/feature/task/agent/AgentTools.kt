package com.pace.app.feature.task.agent

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import com.pace.app.core.model.ModelFailure
import com.pace.app.feature.task.domain.InvalidTask
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun WorkspaceAgentTools.registry() = ToolRegistry {
    tool(workspaceTool<FindTasks>(
        "findTasks",
        """
        按名称、状态筛选任务和步骤。省略查询可浏览工作区。返回 matches 和可选的 nextCursor。
        示例：{"query":"周报","status":"open"}。
        """.trimIndent(),
        ::findTasks,
    ))
    tool(workspaceTool<GetTask>(
        "getTask",
        """
        按已知 ID 读取单个任务或步骤。只有名称时，先用 findTasks 定位。修订已有提案前，用此工具读取原方案和版本。

        返回 task（条目资料）及 steps（该条目下的步骤）。id、parentId、title、description 分别是条目 ID、父任务 ID、标题和说明；顶层任务的 parentId 为 null。importance 是重要性，showProgress 是无步骤顶层任务的「显示进度」开关，startDate 和 expectedDate 是预计起止日期，progress 是 0–4 的进度值，progressPercent 是百分比，done 是条目完成标记，completedOn 是普通任务的完成日期（有记录时返回）。
        arrangements 返回所属顶层任务的安排，每项含 taskId、date、scope（执行范围）和 deferred（是否暂移）；当天条目的 todayState 可能为 pending、completed、deferred、skipped、stopped 或 unavailable。查一个日期范围内的多个任务安排时，用 listArrangements。
        重复任务及其步骤可返回 repeatRule（含 rootId、editable 和规则字段），以及 dueDate（当前轮应做日）、nextDue、canAct、stopped、ended、skipped、completedCount 和最多 10 条 completedRounds（每条含应做日 dueDate 和实际完成日 completedOn）。steps 中有重复轮状态时也会带 canAct。
        pendingGroups 列出本会话中涉及该顶层任务的待确认方案。直接执行时，stagedGroups 单独列出本轮涉及该顶层任务的暂存组。每组包含 groupId、revision 和完整 actions。找不到 ID 时返回 ok=false 和 reason。

        示例：{"taskId":"task-1"}。用户要更改已有待确认安排时，从 pendingGroups 取对应组的 ID、版本和原动作，再构造完整修订。
        """.trimIndent(),
        ::getTask,
    ))
    tool(workspaceTool<ListReminders>(
        "listReminders",
        """
        查询含首尾的本地日期范围内的提醒，最长 366 天。可按顶层任务及状态过滤。
        返回 reminders，每条有 taskId、title、reminderId、date、time 和 status。每页 30 条，续页沿用条件并传 nextOffset。
        示例：{"from":"2026-12-17","to":"2026-12-18","status":"upcoming"}。
        """.trimIndent(),
        ::listReminders,
    ))
    tool(workspaceTool<ListArrangements>(
        "listArrangements",
        """
        查询指定本地日期范围内的执行安排。回答哪天安排了什么、有哪些待推进事项或执行范围是什么时使用。
        日期范围含首尾。范围覆盖今天时，也会收录今天待推进的跨日条目，并保留其原安排日期。

        返回 arrangements，每页最多 30 条，按安排日期、位置和任务 ID 排序。每条含 taskId、title、parentId、date（原安排日）、scope（执行范围）、deferred（是否暂移）、todayState（安排状态）和 carriedIntoToday（是否从较早日期延续到今天）。todayState 的值可为 pending、deferred、completed 或 skipped。无匹配时返回空数组。
        还有结果时返回 nextOffset；翻页时保留日期范围与状态并把该值传给 offset。

        示例：若设备日期是 2026-12-08，查今天待推进的安排传 {"from":"2026-12-08","to":"2026-12-08","status":"pending"}。查今天已暂移或完成的安排时，使用对应状态或省略 status 查看全部。
        """.trimIndent(),
        ::listArrangements,
    ))
    tool(workspaceTool<ReadConversation>(
        "readConversation",
        """
        向前读取当前会话的消息原文。常规模型请求已带最近 ${AgentConversationContext.MessageLimit} 条消息（含本轮用户消息）。用户提到早先的决定、约定或说法，而已收到的消息缺少相关原文时，调用此工具。

        返回按发送顺序排列的数组，每项包含 id（消息 ID）、role（user 或 assistant）和 text（原文）。只返回锚点之前的消息，空数组表示该锚点之前无可读取的消息，或该 ID 未在当前会话找到。要继续往前翻，使用本页第一条消息的 id 作为 before。

        示例：用户说「按上次定的时间做」，已收到的消息里找不到时间，可先传 {}，从最近消息窗口之前读取一页。
        """.trimIndent(),
        ::readConversation,
    ))
    tool(workspaceTool<CalculateCapacity>(
        "calculateCapacity",
        """
        根据给定的可用分钟数和任务／步骤估时计算容量。比较一批工作能否放进可用时间时使用。传入已知的估时；工具不会为条目推算时长。
        自身已完成的条目不计入总量。若某个未完成祖先条目的估时包含步骤，传入的未完成下属条目会去重。任务或步骤 ID 必须存在，同一 ID 只传一次。

        availableMinutes 是输入的可用时间，totalMinutes 是去重后的总估时，remainingMinutes 是两者之差（可为负），shortfall 是缺少的分钟数（最小为 0），buffer 是剩余时间中留作缓冲的部分（最多 15 分钟）。
        countedEstimates 列出计入的 taskId 和 minutes，includedInOtherEstimates 列出被祖先估时覆盖的 ID。combination 按输入顺序挑选在扣除 buffer 后能放下的条目，fitsIndividually 列出每项单独能放下的条目；两者均为 ID 数组。
        conditionalAlternatives 给出可优先做完的条目（fullTaskId、fullTask、fullTaskMinutes）、预留的 bufferMinutes、其他工作可用的 partialWorkMinutes 和适用 condition。这些是时间分配选项，仍需核实部分推进能交付什么。

        示例：{"availableMinutes":60,"tasks":[{"taskId":"task-1","minutes":45},{"taskId":"step-2","minutes":15}]}。若 step-2 是 task-1 下的步骤且两者未完成，总估时为 45 分钟，因为 includesSteps 默认开启。
        """.trimIndent(),
        ::calculateCapacity,
    ))
    tool(proposalTool(this@registry))
}

private fun proposalTool(workspace: WorkspaceAgentTools): Tool<ProposeChange, JsonElement> =
    object : Tool<ProposeChange, JsonElement>(
        typeToken<ProposeChange>(),
        typeToken<JsonElement>(),
        ToolDescriptor(
            name = "proposeChange",
            description = proposalDescription,
            requiredParameters = listOf(
                ToolParameterDescriptor(
                    "actions", "按顺序预演的完整动作列表，每项按 type 填写对应字段，见工具说明。",
                    ToolParameterType.List(
                        ToolParameterType.Object(
                            properties = listOf(ToolParameterDescriptor("type", "动作类型。", ToolParameterType.String)),
                            requiredProperties = listOf("type"),
                            additionalProperties = true,
                        ),
                    ),
                ),
                ToolParameterDescriptor("reason", "简述这组改动对应的目标或安排理由。", ToolParameterType.String),
            ),
            optionalParameters = listOf(
                ToolParameterDescriptor("groupId", "待修订方案的组 ID，修订时与 revision 一起提供。", ToolParameterType.String),
                ToolParameterDescriptor("revision", "待修订方案的当前版本。", ToolParameterType.String),
            ),
        ),
    ) {
        override suspend fun execute(args: ProposeChange): JsonElement = toolResult { workspace.proposeChange(args) }
    }

// Action objects carry command-specific fields. Keep them open in the tool schema so the
// command layer can distinguish omitted patch fields from explicit null and replay stored actions.
private val proposalDescription =
    """
    按 actions 顺序预演用户请求的工作区改动。需要一起执行的动作放在同一组，可涉及多个任务。「每次确认」生成待确认组；「直接执行」暂存到本轮结束，完整回复后由应用写入。修订前用 getTask 读取组，传 groupId、revision 和该组的完整新动作列表。直接执行只可修订本轮暂存组。

    每项 action 都需要 type。已有任务使用查询返回的 taskId。同组内可用较早动作的 ref 引用新建的任务或步骤；ref 由模型起名，须唯一且不得与现有任务 ID 冲突。日期用本地 YYYY-MM-DD。
    - createTask：必填 title。可带 patch（description、startDate、expectedDate、importance、showProgress）、rule、ref。创建的是顶层任务。importance 默认未设置，showProgress 默认关闭。
    - adjustTask：必填 taskId。可带 patch（title、description、startDate、expectedDate、importance、showProgress）和 arrangements。patch 省略的字段保持原值；description 可用空字符串清空。startDate、expectedDate 是一次性顶层任务的预计起止日，可用 null 清除。执行安排使用 arrangements。
    - addReminder：顶层 taskId、time（本地 HH:mm）。一次性必填 date，重复任务不传 date，每个应做日提醒。支持多个时间。
    - updateReminder：taskId、reminderId、time，一次性可改 date。removeReminder：taskId、reminderId。重复任务两种动作默认作用所有后续，仅改或取消一次加 dueDate。
    - 从 getTask 的 task.reminders 获取 reminderId、date、time 和 overrides（单日改时，null 表示该次取消）。预计日期移动且有未来提醒时，adjustTask 必须在 patch 外传 shiftReminders 布尔值。
    - 示例：{"type":"addReminder","taskId":"report","date":"2026-12-18","time":"09:30"}。
    - importance 可用 Critical（关键）、High（优先）、Normal（常规）、Optional（可选）或 null（清除）。showProgress 用 true 开启、false 关闭，只适用于无步骤的顶层任务，开关不改变进度值。带步骤的任务自动显示汇总进度。
    - arrangements 的每项必填 target。为一次性顶层任务添加安排时，省略 fromDate 并传 target:{date,scope}（scope 可选）；移动或修改已有安排时，fromDate 用原安排日期；取消时传原 fromDate 和 target:null。安排用顶层任务 ID，scope 可写这次要推进的步骤。重复任务只支持修改当前可安排的当天条目；跳过轮次用 skipOccurrence。
    - split：必填顶层 taskId 和非空 steps。追加一级步骤；每项必填 title，可带 description、ref。
    - setTaskDone：必填 taskId、done（true 完成，false 撤销）。用于一次性任务或其步骤。
    - deleteTask：必填 taskId。若条目有下级步骤，只有删除范围已明确包含下级时才传 includeChildren:true。
    - updateRecurrence：必填顶层 taskId 和 rule。createTask 和此动作的 rule 都需要 frequency；daily 表示每日；weekly 必填非空 weekdays（1 为周一，7 为周日）；range 必填 start 和 end（日期范围首尾，含首尾）。
    - stopRecurrence、resumeRecurrence：必填顶层 taskId，停止或恢复重复规则。
    - setOccurrenceDone：必填重复任务或步骤的 taskId、dueDate（轮次的应做日）、done（true 完成，false 撤销）。
    - skipOccurrence、restoreOccurrence：必填顶层 taskId、dueDate，跳过或恢复该轮次。

    回执 ok=true 时，status 为 pending_confirmation、staged_for_execution 或 no_changes。pending_confirmation 返回 group（groupId、revision）和 cards（每张含 taskId、title、changes）；staged_for_execution 返回 group 和 changes（每项含 taskId、title、changes），表示预演通过，等待应用在本轮结束时写入。no_changes 表示无有效改动。ok=false 时查看 reason；若返回冲突的 groups，先用 getTask 查看原组后再修订。

    示例：{"reason":"新建周报并添加第一步","actions":[{"type":"createTask","title":"提交周报","ref":"report"},{"type":"split","taskId":"report","steps":[{"title":"汇总本周进展"}]}]}
    """.trimIndent()

private inline fun <reified Args> workspaceTool(
    name: String,
    description: String,
    crossinline execute: suspend (Args) -> JsonElement,
): Tool<Args, JsonElement> = object : Tool<Args, JsonElement>(
    typeToken<Args>(), typeToken<JsonElement>(), name, description,
) {
    override suspend fun execute(args: Args): JsonElement = toolResult { execute(args) }
}

private inline fun toolResult(block: () -> JsonElement): JsonElement = try {
    block()
} catch (failure: InvalidTask) {
    toolError(failure.error.name)
} catch (failure: ModelFailure) {
    toolError(failure.message.orEmpty())
}

internal fun toolError(message: String) = buildJsonObject {
    put("ok", false)
    put("reason", message)
}

@Serializable
internal data class FindTasks(
    @property:LLMDescription("按任务或步骤标题查找，省略时查询全部。") val query: String? = null,
    @property:LLMDescription("open 为未完成，completed 为已完成，省略时不限状态。") val status: TaskSearchStatus? = null,
    @property:LLMDescription("续页使用上次返回的 nextCursor，并保留查询和状态。") val cursor: String? = null,
)

@Serializable
internal enum class TaskSearchStatus {
    @SerialName("open") Open,
    @SerialName("completed") Completed,
}

@Serializable
internal data class GetTask(
    @property:LLMDescription("要读取的顶层任务或步骤 ID，可从 findTasks 或已有上下文取得。") val taskId: String,
)

@Serializable
internal data class ListReminders(
    @property:LLMDescription("起始日期 YYYY-MM-DD。") val from: String,
    @property:LLMDescription("结束日期 YYYY-MM-DD。") val to: String,
    @property:LLMDescription("可选顶层任务 ID。") val taskId: String? = null,
    @property:LLMDescription("upcoming 表示未来，past 表示已到点，省略查全部。") val status: String? = null,
    @property:LLMDescription("续页传 nextOffset。") val offset: Int = 0,
)

@Serializable
internal data class ListArrangements(
    @property:LLMDescription("本地起始日期，YYYY-MM-DD，包含当天。") val from: String,
    @property:LLMDescription("本地结束日期，YYYY-MM-DD，包含当天，须等于或晚于 from。") val to: String,
    @property:LLMDescription("省略时返回所有状态，包括可能出现的 skipped。") val status: ArrangementSearchStatus? = null,
    @property:LLMDescription("跳过的匹配条数，默认 0。续页使用上一页的 nextOffset。") val offset: Int = 0,
)

@Serializable
internal enum class ArrangementSearchStatus(val value: String) {
    @SerialName("pending") Pending("pending"),
    @SerialName("deferred") Deferred("deferred"),
    @SerialName("completed") Completed("completed"),
}

@Serializable
internal data class ReadConversation(
    @property:LLMDescription("作为起点的消息 ID。省略时用最近消息窗口最早一条的 ID。结果不含锚点。") val before: String? = null,
    @property:LLMDescription("最多读取的消息条数，1–40，默认 20。") val limit: Int = 20,
)

@Serializable
internal data class CalculateCapacity(
    @property:LLMDescription("用户在这次安排中可投入的总分钟数，须为非负整数。") val availableMinutes: Int,
    @property:LLMDescription("待比较的估时条目。顺序影响 combination 的选择。") val tasks: List<TaskEstimate>,
)

@Serializable
internal data class TaskEstimate(
    @property:LLMDescription("工作区中已有的任务或步骤 ID。") val taskId: String,
    @property:LLMDescription("这项工作的预计分钟数，须为非负整数。") val minutes: Int,
    @property:LLMDescription("预计分钟数是否已包含下属步骤。默认 true，仅估算条目自身时传 false。")
    val includesSteps: Boolean = true,
)

@Serializable
internal data class ProposeChange(
    val actions: List<JsonObject>,
    val reason: String,
    val groupId: String? = null,
    val revision: String? = null,
)
