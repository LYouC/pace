# 任务提醒

[ReminderNotifications](ReminderNotifications.kt) 读取已提交的 Workspace，串行调度本机通知。本机通知未开启，且用户未选日历或日历同步报错时，才检查任务偏好并记录首次通知权限询问。[CalendarDelivery](CalendarDelivery.kt) 使用 [CalendarStore](CalendarStore.kt) 同步用户选定的日历。规则和历史在任务领域层，平台访问留在这里。系统注册的 [ReminderReceiver](../../../ReminderReceiver.kt) 保持原组件名及 URI。

用 ReminderTest、CalendarReminderTest 验证分钟、重复例外和历史，设备运行 ReminderNotificationTest、CalendarStoreTest 验证注册及日历同步。
