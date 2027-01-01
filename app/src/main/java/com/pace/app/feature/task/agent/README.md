# Agent

- [AgentCoordinator.kt](AgentCoordinator.kt) 管理发送、取消、手动重试和会话隔离。每轮开始时读取执行方式，整轮成功后按该方式提交。
- [AgentContext.kt](AgentContext.kt) 整理设备时间、能量、偏好和相关任务。
- [AgentSystemPrompt.kt](AgentSystemPrompt.kt) 用一段多行文本维护角色、安排原则、历史查阅规则、确认规则和案例，并按本轮数据拼接工作区与会话状态。
- [AgentRuntime.kt](AgentRuntime.kt) 给 Koog 单轮策略提供系统消息、近期会话和本轮工具。Koog 逐个执行工具、回传结果并继续请求，直到模型给出最终回复。Koog 将填写的思考强度写入 OpenAI 兼容请求的 `reasoning_effort` 字段，留空时由服务采用默认值。
- [AgentTools.kt](AgentTools.kt) 用 Koog `ToolRegistry` 注册工具并解码 Kotlin 参数。查询工具的 Schema 由可序列化类型和 `@LLMDescription` 生成。提案使用 Koog 的 `ToolDescriptor` 声明开放的动作对象，预演和确认按动作类型校验字段，区分省略字段和显式清空。工具说明的维护依据见[工具说明参考](../../../../../../../../../../docs/AGENT_TOOL_PROMPT_REFERENCES.md)。
- [WorkspaceAgentTools.kt](WorkspaceAgentTools.kt) 执行任务、安排、容量和会话查询，在本轮暂存模型提出的调整组。
- [AgentCommands.kt](AgentCommands.kt) 将模型动作转为工作区命令。[AgentChangeProposal.kt](AgentChangeProposal.kt) 预演整组、按顶层任务生成终态差异，并在确认或直接执行时重验。
- [KoogModelTransport.kt](../../../core/model/KoogModelTransport.kt) 通过 Koog 的 Ktor 客户端和 OkHttp 引擎接入模型，将流式增量用于界面预览，交给 Koog 单轮策略处理已完成的回复。暂时性故障由 Koog 重试当前请求，每轮合计最多三次。此处配置 HTTPS、结束状态校验、错误文案和脱敏请求预览。分片测试覆盖服务发出的空文本占位符，客户端在 Koog 合并分片前去除该占位符。[FakeModelTransport.kt](FakeModelTransport.kt) 用于离线调试。

工具回执和对应调用一起交给 Koog 生成后续请求。Koog 1.1.1 已[修复工具参数重复编码](https://github.com/JetBrains/koog/pull/2096)。Chat Completions 的 `tool_calls[].function.arguments` 保持为 JSON 字符串，解析一次即可得到原参数对象。升级时用 `AgentProtocolTest` 核对分片调用、多工具回传和重试的请求体。

当前运行轮次记录已持久化的用户请求 ID。界面借它在 Room 返回完成状态和助手消息时收起同一请求的预览。

「测试连接」沿用聊天的模型、OpenAI 兼容参数和流式客户端，发送一次固定样例。测量从发起请求到流结束的耗时，按服务返回的 token 用量计算平均速度。服务返回思考 token 或流式思考内容时显示已使用思考。

对话从兼容的 `reasoning_content` 或 `reasoning` 分片接收思考文本，与正文预览和工具状态一同发布为本轮运行状态。自动重试移除失败请求的思考分片，保留本轮已完成请求的分片。思考文本仅用于本轮界面显示，完成、取消或失败后清理。

「每次确认」将待确认组与助手回复一同保存。每个待确认任务一张卡，关联卡片同组提交。修订更新原组与卡片，点击确认绑定版本。

「直接执行」覆盖所有现有工作区改动。`proposeChange` 返回 `staged_for_execution` 时，动作仍在本轮暂存。本轮得到完整回复后，重验并在同一事务中应用所有暂存组，根据实际提交的差异生成普通消息。预演后的正文预览显示「正在处理改动」，提交成功后显示回复。旧待确认卡可照常处理，直接执行只修订本轮暂存组。两种模式下，目标、日期或删除范围等关键信息仍无法确定时先澄清，普通问答直接回复。取消或失败保留原请求供重试。

安排和重复规则归顶层任务。Agent 可以把步骤名称写入父任务的执行范围，并用步骤 ID 记录完成。重复任务的步骤使用父任务当前可操作的应做日，补勾也遵循这一规则。

创建和编辑可指定重要性及「显示进度」。编辑时省略字段沿用原值，`importance: null` 清除重要性。无步骤的顶层任务用 `showProgress` 控制进度条，开关保留进度值。任务查询返回开关，调整卡分别展示两个字段的变动。

验证入口见 [app/README.md](../../../../../../../../../README.md)。

## 任务提醒

`listReminders` 按本地日期范围查询，最多 366 天，按 taskId、upcoming 或 past 过滤，每页 30 条。历史依据预定时间。用 `getTask` 读取顶层任务有效设置、提醒 ID 和单轮例外。

`proposeChange` 接受 addReminder、updateReminder、removeReminder。时间使用 HH:mm，普通提醒指定 date，重复提醒跟随应做日，可用 dueDate 单独调整或取消。adjustTask 移动预计日期且有未来提醒时须传 shiftReminders。预演及确认共用领域校验，改动进入同一张任务卡。提示词带有通知权限状态。设备权限只能由用户开启。
