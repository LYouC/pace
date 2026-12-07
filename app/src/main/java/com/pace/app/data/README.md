# 工作区数据

[RoomWorkspace.kt](RoomWorkspace.kt) 实现领域模块定义的存储接口，负责 Room 数据映射、快照订阅和事务写入。工作区操作由领域模块执行。内存存储实现位于 JVM 测试源码。

跨天待推进直接读取原安排。暂移写入当天记录，原排入日期和范围继续可查。聚焦和调序在同一事务内更新参与的安排。

[RoomChatStore.kt](RoomChatStore.kt) 保存会话、消息、草稿、调整卡和确认组。消息和会话按写入顺序排序。上下文在一次事务读取，按同一会话的消息游标翻页，已处理卡随关联消息提供结果。会话最多保留 1,000 段，清理保护活跃请求。正式回复与提案一次保存。确认时在同一事务内校验卡组版本、调用工作区业务更新并保存卡片结果。升级至数据库 v2 保留任务、消息和卡片记录，旧版仍待确认的卡片需重新提议。

[WorkbenchPreferences.kt](WorkbenchPreferences.kt) 保存主题、明确偏好和手动能量。[ModelSettingsStore.kt](ModelSettingsStore.kt) 保存 HTTPS 地址、模型名和加密 API Key。凭据文件排除在云备份和设备传输之外。
