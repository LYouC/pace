# Agent

- [AgentCoordinator.kt](AgentCoordinator.kt) 管理发送、取消、重试和会话隔离。
- [AgentContext.kt](AgentContext.kt) 整理设备时间、能量、偏好和相关任务。
- [AgentSystemPrompt.kt](AgentSystemPrompt.kt) 用一段多行文本维护角色、安排原则、历史查阅规则、确认规则和案例，并按本轮数据拼接工作区与会话状态。
- [AgentToolRunner.kt](AgentToolRunner.kt) 提供任务、安排、容量和会话查询，并暂存模型提出的调整组。模型按需调用，普通对话可直接结束。
- [AgentToolDefinitions.kt](AgentToolDefinitions.kt) 集中维护发给模型的工具说明和参数 Schema。工具说明交代调用场景、回执和示例，参数说明记录字段含义、默认值和分页方法。编辑时对照执行和动作校验逻辑。编写依据见[工具说明参考](../../../../../../../../docs/AGENT_TOOL_PROMPT_REFERENCES.md)。
- [AgentCommands.kt](AgentCommands.kt) 将模型动作转为工作区命令。[AgentChangeProposal.kt](AgentChangeProposal.kt) 预演整组、按顶层任务生成终态差异，并在确认时重验。
- [KoogModelTransport.kt](KoogModelTransport.kt) 接入 Koog 的 OpenAI 兼容流式客户端。去除服务发出的空文本占位符，避免工具参数分片被提前结束。[FakeModelTransport.kt](FakeModelTransport.kt) 用于调试。

业务写入由用户确认。每个待确认任务只出一张卡，关联卡片同组提交。修订更新原组与卡片，点击确认绑定版本。取消或失败保留原请求，暂存提案随本轮完成才落库。Agent 使用本会话原话和工作区数据。

安排和重复规则归顶层任务。Agent 可以把步骤名称写入父任务的执行范围，并用步骤 ID 记录完成。重复任务的步骤使用父任务当前可操作的应做日，补勾也遵循这一规则。

验证入口见 [app/README.md](../../../../../../../README.md)。
