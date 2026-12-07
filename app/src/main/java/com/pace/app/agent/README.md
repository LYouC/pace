# Agent

- [AgentCoordinator.kt](AgentCoordinator.kt) 持有请求生命周期，处理发送、取消、重试和会话隔离。
- [AgentContext.kt](AgentContext.kt) 提供设备时间、今日候选、能量、偏好和任务背景，跨天待推进项带原排入日期和范围。
- [AgentToolRunner.kt](AgentToolRunner.kt) 执行有限工具循环，预演动作，形成终答和调整卡。
- [AgentCommands.kt](AgentCommands.kt) 校验授权、日期和工作区状态，将命令应用到快照。[AgentProposalSummary.kt](AgentProposalSummary.kt) 生成调整说明。
- [OpenAiModelTransport.kt](OpenAiModelTransport.kt) 调用用户配置的 HTTPS 服务。[FakeModelTransport.kt](FakeModelTransport.kt) 提供调试用的固定响应。

普通操作和 Agent 共用业务规则。拆分以顶层任务为目标，新增一级步骤。直接变更、调整卡决定和正式回复按事务提交。调整卡统一保存命令与校验值，接受时重新校验，拆分可独立确认。取消或失败保留原用户请求供重试。上下文预览由本机读取，开发包的实发请求预览脱敏后仅留在内存。

协议、资格和授权以 AGENTS.md 所列 Agent 设计及场景用例为准。
