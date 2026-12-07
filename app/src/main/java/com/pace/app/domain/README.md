# 领域

- [WorkspaceCalendar.kt](WorkspaceCalendar.kt) 从同一次时钟采样读取设备本地日期、时区和跨日等待时间。
- [Task.kt](Task.kt) 负责任务树、版本、日期、完成联动和权重。写入时只有顶层任务可以新增一级步骤，已有嵌套记录按原归属处理。任务预计日期、队列日期、重复应做日和实际完成日是独立概念。
- [TodayPlan.kt](TodayPlan.kt) 建立今日分组和队列动作，从最新的有效普通安排投影跨天待推进项。暂移用发起任务 ID 标识来源，恢复保留范围及本次组内顺序。
- [RepeatPlan.kt](RepeatPlan.kt) 计算重复规则、当轮资格、历史、进度、跳过和停止。
