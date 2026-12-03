# UI

将工作区投影渲染成原生 Compose 界面，按 Activity 生命周期订阅状态。业务规则通过领域和数据接口获得。

| 文件 | 职责 |
| --- | --- |
| [TodayViewModel.kt](TodayViewModel.kt) | 将工作区快照与本地日期映射为 `TodayUiState` |
| [WorkspaceScreen.kt](WorkspaceScreen.kt) | `WorkspaceScreen` 由 Activity 调用，含主题基础色、空态和两组静态预览 |

Repository 快照和领域日期进入 ViewModel，Compose 渲染状态。预览用固定日期及虚构内容。完整导航、主题持久化和跨午夜刷新按 [实施计划](../../../../../../../../PLAN.md) 开发。
