# 工作区数据

[WorkspaceRepository.kt](WorkspaceRepository.kt) 定义工作区快照和写入入口。[RoomWorkspace.kt](RoomWorkspace.kt) 使用 `pace.db` 和 Room 实体定义当前表结构。[WorkspaceMutations.kt](WorkspaceMutations.kt) 复用领域命令，核对任务版本、日期、轮次和删除范围。列表删除与详情删除使用同一范围校验，写入失败按事务处理。内存实现仅位于 JVM 测试源码。

跨天待推进直接读取原安排。暂移写入当天记录，原排入日期和范围继续可查。聚焦和调序在同一事务内更新参与的安排。

[RoomChatStore.kt](RoomChatStore.kt) 保存会话、消息、草稿、调整卡和确认组。消息和会话按写入顺序排序。上下文在一次事务读取，按同一会话的消息游标翻页，已处理卡随关联消息提供结果。会话最多保留 1,000 段，清理保护活跃请求。正式回复与提案一次保存。确认时由 Room 读取卡组版本和工作区，重验并在同一事务执行整组。升级至数据库 v2 保留任务、消息和卡片记录，旧版仍待确认的卡片需重新提议。

[WorkbenchPreferences.kt](WorkbenchPreferences.kt) 保存主题、明确偏好和手动能量。[ModelSettingsStore.kt](ModelSettingsStore.kt) 保存 HTTPS 地址、模型名和加密 API Key。凭据文件排除在云备份和设备传输之外。
