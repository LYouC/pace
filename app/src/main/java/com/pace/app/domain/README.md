# 领域

纯 Kotlin 模块，承载本地日期和后续共享的任务业务规则。

| 文件 | 职责 |
| --- | --- |
| [WorkspaceCalendar.kt](WorkspaceCalendar.kt) | 将注入的时钟和时区解析为 `LocalDate` |

`WorkspaceCalendar.today()` 供调用者读取工作区的当天日期。每次调用读取当前设备时区，可用固定时钟测试跨日。冻结本轮日期由后续事务和 Agent 请求生命周期负责。
