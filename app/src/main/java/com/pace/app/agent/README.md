# Agent

- [AgentCoordinator.kt](AgentCoordinator.kt) 管理发送、取消、重试和会话隔离。
- [AgentContext.kt](AgentContext.kt) 整理设备时间、能量、偏好和相关任务。
- [AgentToolRunner.kt](AgentToolRunner.kt) 提供任务、安排、容量和会话查询，并暂存模型提出的调整组。模型按需调用，普通对话可直接结束。
- [AgentCommands.kt](AgentCommands.kt) 复用工作区领域规则。[AgentChangeProposal.kt](AgentChangeProposal.kt) 预演整组、按顶层任务生成终态差异，并在确认时重验。
- [KoogModelTransport.kt](KoogModelTransport.kt) 接入 Koog 的 OpenAI 兼容流式客户端。去除服务发出的空文本占位符，避免工具参数分片被提前结束。[FakeModelTransport.kt](FakeModelTransport.kt) 用于调试。

业务写入由用户确认。每个待确认任务只出一张卡，关联卡片同组提交。修订更新原组与卡片，点击确认绑定版本。取消或失败保留原请求，暂存提案随本轮完成才落库。Agent 使用本会话原话和工作区数据。

验证入口见 [app/README.md](../../../../../../../README.md)。详细规则见 AGENTS.md 所列 Agent 设计。
