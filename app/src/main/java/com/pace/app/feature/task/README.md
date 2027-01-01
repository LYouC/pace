# 任务工作区

应用外层挂载 [WorkspaceScreen](ui/WorkspaceScreen.kt) 并提供设置页。工作区负责今日、所有任务、详情和任务对话。只读与本次修改直接相关的行。

| 范围 | 调用与验证 |
| --- | --- |
| [任务界面](ui/README.md) | TodayViewModel 订阅工作区，TaskMenuTest 验证手势 |
| [领域](domain/README.md) | Workspace 接收手动或 Agent 命令，TaskTreeTest、TodayPlanTest、RepeatPlanTest 验证规则 |
| [存储](data/README.md) | RoomWorkspace 与 RoomChatStore 共用事务，RoomAcceptanceTest 验证重开 |
| [任务 Agent](agent/README.md) | 协调器负责会话和工具，AgentProtocolTest、AgentRecoveryTest 验证预演、确认、执行与恢复 |
| [提醒](reminder/README.md) | 按提交结果同步系统通知和已选日历 |
