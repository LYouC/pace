# 工作区数据

全局偏好与凭据由[公共能力](../../../core/README.md)管理。

[RoomWorkspace.kt](RoomWorkspace.kt) 实现领域模块定义的存储接口，负责 Room 数据映射、快照订阅和事务写入。工作区操作由领域模块执行。内存存储实现位于 JVM 测试源码。

跨天待推进直接读取原安排。暂移写入当天记录，原排入日期和范围继续可查。聚焦和调序在同一事务内更新参与的安排。

当前数据库为 `workspace.db`，通过 [RoomReminders.kt](RoomReminders.kt) 从版本 1 增量升级至版本 2，新增提醒、单轮例外和历史表。历史只随任务删除，规则记录本地结算时间。任务和重复轮次通过 `CompletionRow` 保存实际完成日 `completedOn` 和顺序 `completionOrder`。两个字段一起写入或清空。任务、轮次和安排在同一事务中保存，重开后按记录的顺序还原今日已完成列表。

[RoomChatStore.kt](RoomChatStore.kt) 保存会话、消息、草稿、调整卡和确认组。消息和会话按写入顺序排序。上下文在一次事务读取，按同一会话的消息游标翻页，已处理卡随关联消息提供结果。会话最多保留 1,000 段，清理保护活跃请求。确认模式将正式回复与提案一次保存，确认时在同一事务内校验卡组版本、调用工作区业务更新并保存卡片结果。直接执行在同一事务内重验并写入工作区改动、实际结果消息和完成状态。

[WorkbenchPreferences.kt](WorkbenchPreferences.kt) 保存明确偏好、手动能量、Agent 执行方式、最近会话和首次通知询问记录。通知询问沿用 workbench 文件中的 `askedForNotifications`，用 PreferencesTest 验证重开后不再重复询问。没有已保存的执行方式时默认「每次确认」。
