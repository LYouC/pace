# Android 架构与数据设计

## 实施方案

**Android 建议**：Kotlin、Jetpack Compose、Material 3、单 Activity 与 Compose 导航。业务使用纯 Kotlin 代码，协程与 `Flow` 驱动页面 `ViewModel`，Room 持久化，模型接口使用支持可取消流式 HTTP 的客户端配合 Kotlin 序列化。第一阶段可在一个 Gradle app 中按职责分包；等接口稳定或有独立测试与分工需求后再拆 Gradle 模块。库版本和 SDK 范围在新项目启动时固定。[Android 架构建议](https://developer.android.com/topic/architecture/recommendations) · [Room 文档](https://developer.android.com/training/data-storage/room)

```text
Compose 页面 / 抽屉与导航
         ↓ 用户意图                   ↑ UI State
ViewModel / 会话运行协调者 ← Repository Flow
         ↓                                       
领域查询与命令（任务树、日期轮次、进度、方案）
         ↓                               ↑
WorkspaceRepository / 原子事务     Agent 按提案预演，用户确认后提交
         ↓                               ↕
Room 本地工作区                   模型传输与凭据存储
```

| Kotlin 职责 | 接口与依赖 | 桌面对应 |
| --- | --- | --- |
| `feature.today` | 订阅 `TodayUiState`；入队、暂移、调序、聚焦、完成、跳过可转成领域命令；页面只持有交互状态 | `renderer/App.vue` 今日分支、`taskGroups.ts`、`taskDrag.ts`、`TaskCard.vue` |
| `feature.tasks` | 总表查询、组合筛选、管理、详情草稿、一次提交任务和步骤 | `App.vue` 总表、`TaskEditor.vue`、`taskSelection.ts` |
| `feature.settings`／共享设计组件 | 应用主题、偏好、模型公开配置和状态，主题和配置各走其接口 | `style.css`、`portrait.css`、`ModelSettings.vue` |
| `feature.chat` | 当前会话、历史和草稿，订阅运行快照，传递发送／取消／卡片决定 | `AgentLauncher.vue`、`AgentSheet.vue`、`ChatPanel.vue`、`ChatHistory.vue` |
| `domain` | 定义模型、封闭命令集、错误类型和纯业务计算。接受 `Clock` 与 `ZoneId` 或已固定本轮的 `LocalDate` | `domain/model.ts`、`operations.ts`、`recurrence.ts`、`progress.ts`、`conversations.ts` |
| `data.workspace` | 订阅一致的工作区投影；读改写事务；校验业务版本和日期；维护表与索引 | `persistence/storage.ts`、`renderer/stores/workspace.ts` |
| `agent` | 上下文、工具、协议、单轮生成、预演和最终提交，应用层复用领域命令；支持假传输 | `agent/context.ts`、`capacity.ts`、`runtime.ts`、`turn.ts`、`prompt.ts` |
| `data.model` | 读写公开配置和凭据；构建受控客户端，将网络异常映射到可恢复或不可恢复错误 | `agent/config.ts`、宿主装配 |

## 领域入口与页面状态

- `observeToday(date)`、`observeTaskList(filter)`、`observeTask(taskId)`、`observeHistory(page)` 和 `observeSession(sessionId)` 提供读取接口；细分投影共享一致的工作区来源。Compose 绑定 `UiState` 和用户意图，业务判断与数据库写入集中在应用层。预览可由样例数据直接渲染每种状态。
- 今日查询一次计算日期命中和待推进队列，并保留区间命中、原排入日期、暂移与跳过。跨天待推进沿用原记录。同一个业务结果供近期 UI、一键优化的可用性、Agent 上下文、方案目标校验与未来查询去重使用。日期判定和候选去重以[专项规则](../01-产品与规则/03-重复轮次、步骤、进度与跨天任务.md)为准。任务和步骤共用数据结构，以 `parentId` 表达归属。新增步骤的写入仅接受顶层任务作为父项，旧库按已有关系读取。
- `SaveTask`、`DeleteTaskTree`、`SetTaskDone`、`SetTaskProgress`、`ScheduleToday`、`DeferToday`、`MoveTodayGroup`、`SetOccurrenceDone`、`SkipOccurrence`、`RestoreOccurrence`、`UpdateRecurrence`、`StopRecurrence`、`ResumeRecurrence`、`RespondToCard` 都有明确参数和结果。优先把无效日期、已过期写入、数据冲突与无权限转换为用户可理解的反馈。
- 当前标签、弹层、筛选、列表滚动位置和聚焦选择适合页面状态；主题、最近会话、消息、想法草稿、方案、能量与偏好属于持久数据。使用稳定 ID 恢复导航和滚动，避免把大对象和凭据放入导航参数。抽屉可见性与请求生命周期独立。

## Room 数据模型建议

桌面 v15 用单行 JSON 快照、SQLite WAL 和事务存储全状态。Android 首版可用下表的关系结构，独立数据库版本。命令层在事务中读写完整受影响范围；Agent 卡片中异构动作可先用带版本的严格序列化字段。数据导入需要单独定义，见[待定事项](../04-实施与验收/03-待定事项.md)。

| 表或集合 | 主键和关键字段 | 约束或读法 |
| --- | --- | --- |
| `Task` | `id`，`parentId`、名称、说明、重要性、预计起止、显示进度、权重整数、普通档位、`version`、`updatedAt` | `parentId` 索引；删除级联。日期与规则仅顶层按类型使用。完成由普通档位 4 表达，全树可显式更新。 |
| `Arrangement` | `(localDate, taskId)`，`scope`、`position`、轮次安排版本与适用状态 | 用日期和位置查队列，任务 ID 查安排；每任务同日唯一。普通完成从任务派生，重复从轮次派生。 |
| `DeferredToday` | `(localDate, taskId)`，暂移组的有序安排与原范围 | 同天恢复出队尾，跨日清理；能还原组内成员与范围。 |
| `RepeatRule` / `RepeatSchedule` | 顶层 `taskId`，规则、星期或起止、`since`、`previousDate`、`skippedDate`、`stoppedOn` | `RepeatRule` 定义匹配，`RepeatSchedule` 保留排期水位和停止状态；两者也可做成一张表。 |
| `RepeatCompletion` | `(rootId, dueDate)`，`completedOn` | 顶层一轮一行，计数取行数；历史按应做日排序。 |
| `RepeatTaskProgress` | `(rootId, dueDate, taskId)`，档位 1–4，缺省为 0 | 保留同一轮的父子结果，完成和进度同步事务；对应日期切换读新键。 |
| `SkippedOccurrence` | `(dueDate, taskId)`，快照、同组根、原前后相邻任务 ID | 支持顺序恢复与处理部分步骤被跳过；父子删除级联。 |
| `Session`、`Message` | 会话 ID、标题、创建时间、输入草稿；消息 ID、会话 ID、角色、文本、时间、来源、方案引用 | `(sessionId, createdAt)` 索引，会话删除级联消息和草稿。触及 1000 条时淘汰活动最早的非当前会话。 |
| `Proposal`、`AdjustmentCard` | 组 ID、关联消息、版本、预演日期、有序动作和校验值；卡 ID、任务目标、最终差异、理由、状态和失败原因 | 同一会话的每个顶层任务只有一张待确认卡。关联卡片同组确认，历史卡保留标题快照。 |
| `WorkspaceMeta` | 单例，当前会话、`revision`、主题、偏好、能量值、来源、更新时间 | 工作区真源；只有不参与业务一致性的 UI 缓存才考虑额外轻量存储。 |
| `ModelSettings` | 公开字段为地址、模型名、是否有凭据 | 使用独立应用私有存储；使用 Android Keystore 的密钥加密凭据，保存密文。 |

## 一致性、生命周期、隐私

1. 可持久化日期用 `LocalDate`，显示时来自当前设备时区；历史事件用 `Instant`，另保留已记录的应做日与勾选日。每次读取／写入前确认本地日期。启动、回到前台、时区／系统日期变化和前台跨午夜时刷新当天投影；按需更新，保持幂等。测试注入 `Clock`，覆盖月末、年末、闰日和夏令时换算。
2. 批量编辑、父子完成、轮次结算、移期和整卡都需要事务。界面普通命令检查版本；过期时刷新并提示重试，保留草稿。卡片读最新快照，用卡片状态、原安排、任务版本、轮次和后代范围判断；其他无关修改不必让普通计划卡全部失效。
3. Agent 用户消息先保留；助手回复和待确认方案一次保存。用户确认时核对组版本、预演日期和工作区，整组变更在事务内执行。用 `runId` 派生稳定消息 ID 或单独唯一运行键，区分请求已经提交和真正重试。仍在进行的请求绑定会话，收起界面或旋转应能恢复观察。进程结束后的恢复以已持久化内容和显式重试为基础。
4. 新安装建立当前 Room 数据库。v1 升到 v2 保留任务、对话和卡片记录，升级前未确认的方案需重新提议。模型配置存于应用私有偏好，配置异常时手动工作台仍可使用。API Key 用 Android Keystore 保护的密钥加密，模型凭据文件排除在云备份和设备传输之外。[Android Keystore](https://developer.android.com/privacy-and-security/keystore)
