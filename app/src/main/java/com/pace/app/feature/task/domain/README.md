# 领域

[重要性文案](ImportanceLabel.kt) 和 [重复规则文案](RepeatRuleLabel.kt) 供任务页面与变更预演共用。领域层不依赖 UI 或 Android。

- [Workspace.kt](Workspace.kt) 定义工作区查询、命令和存储接口。共享的 [WorkspaceView.kt](WorkspaceView.kt) 投影任务、队列和轮次，[WorkspaceMutations.kt](WorkspaceMutations.kt) 执行任务校验和状态变更。Agent 预演、确认和直接执行使用 [WorkspaceDraft.kt](WorkspaceDraft.kt) 执行同一套命令。
- [DeviceCalendar.kt](../../../core/time/DeviceCalendar.kt) 从同一次时钟采样读取设备本地日期、时区和跨日等待时间。
- [WorkspaceChange.kt](WorkspaceChange.kt) 按顶层任务汇总预演差异，包含重要性和「显示进度」的改动。显示开关随任务资料保存，进度数值由独立的任务或轮次记录提供。
- [Task.kt](Task.kt) 负责任务树、版本、日期、完成联动和权重。写入时只有顶层任务可以新增一级步骤，已有嵌套记录按原归属处理。任务预计日期、队列日期、重复应做日和实际完成日是独立概念。
- `Workspace.moveToToday` 在写入事务内核对设备日期，`TaskTree.moveToToday` 校验版本和操作资格，将一次性顶层任务的预计开始日移到今天，已有预计结束日按相同天数平移。保留步骤、进度及全部安排记录。
- [TodayPlan.kt](TodayPlan.kt) 按顶层任务建立今日队列，步骤随父任务呈现。跨天待推进读取最新有效安排，暂移后恢复原范围。「今日已完成」按设备实际完成日筛选顶层任务，独立于今日队列和预计日期。步骤单独勾选不进入该分区。
- 新建时可请求把未完成的一次性任务排入当天队尾。任务、步骤和今日安排在一次工作区写入中保存，沿用「加入待推进」的排序规则。预计日期不决定是否入队，重复任务仍由应做日决定。
- 一次性任务和当前重复轮次共用 `Completion`，保存完成日期和写入顺序。完成时从工作区现有记录分配下一个序号，重复保存已完成状态不会更新顺序。补勾按实际完成日展示，恢复按原应做日处理。取消整项完成时清零进度和步骤，保留原安排。
- [RepeatPlan.kt](RepeatPlan.kt) 按父任务确定可操作轮次。步骤在同一轮保存自己的进度，父任务完成时计次，父任务可补做的轮次也支持逐项补勾。

[Reminders.kt](Reminders.kt) 按设备本地分钟投影未来时间和历史。修改工作区前先结算有效提醒，再保存新状态。完成、跳过或停止期间不补记。重复例外以应做日为键，空值表示取消该次。

[CalendarReminders.kt](CalendarReminders.kt) 投影日历所需的一次性提醒和完整重复规则。排除已结束轮次和单日例外，单次改时单独生成日程。无需每天打开 pace 展开下一轮。
