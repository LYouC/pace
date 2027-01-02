# pace 技术架构

pace 是本地优先的原生 Android 应用，运行基线为 Android 17（API 37）。任务、安排、进度和会话保存在设备上，日常任务操作可离线完成。模型交互和 GitHub 更新请求均由用户主动发起。

## 技术选型

| 范围 | 当前方案 |
| --- | --- |
| 构建与语言 | Kotlin、Gradle Wrapper、Android Gradle Plugin。应用在单个 Gradle 模块 `:app` 中按包分层。 |
| 界面与状态 | 单 Activity，Jetpack Compose 与 Material 3 构建界面，Navigation Compose 管理页面导航。AndroidX ViewModel、Kotlin 协程和 `StateFlow` 驱动页面状态。 |
| 任务与会话存储 | Room 管理本机 SQLite 数据库 `workspace.db`，通过 KSP 生成代码。工作区、会话、消息、草稿、调整卡和确认组共用数据库，关联写入通过事务完成。 |
| 偏好与凭据 | `SharedPreferences` 分开保存工作台偏好和模型配置。API Key 用 Android Keystore 中的密钥加密后存入应用私有偏好，凭据文件排除在云备份和设备传输之外。 |
| Agent 与模型 | Koog 使用用户配置的 OpenAI 兼容模型，负责流式处理、工具 Schema 和参数解码、工具调用循环及模型请求重试。pace 管理本机会话、工具业务、预演、确认和直接执行。调试构建支持假传输和脱敏请求预览。 |

SDK 和依赖声明见 [app/build.gradle.kts](../app/build.gradle.kts)，库版本见 [Gradle 版本目录](../gradle/libs.versions.toml)。

## 包结构与依赖方向

保留单个 `:app` 和手动装配。根入口只接线，`shell` 管理启动与应用级界面，`feature/task` 管理任务工作区，`core` 提供无业务依赖的公共能力。应用外层可组合功能，公共代码不能反向引用任务或应用入口。功能间通过装配层传递明确的操作，不能直接访问对方数据库。组件按实际复用需求提取，任务展示规则留在任务模块。

按 [应用外层](../app/src/main/java/com/pace/app/shell/README.md)、[任务](../app/src/main/java/com/pace/app/feature/task/README.md) 和 [公共能力](../app/src/main/java/com/pace/app/core/README.md) 查找实现。PaceRoot 将设置界面和打开模型设置的操作传给工作台。任务功能不引用 shell。Android 的 MainActivity、PaceApplication、ReminderReceiver 保留原包名。提醒模块仅以 MainActivity 和 ReminderReceiver 为显式 Intent 目标，工作区、设备时间与后台作用域由装配层提供。

迁移不改变 Android 组件身份、提醒 URI、Room 表结构、偏好键和凭据别名。JVM 测试 PackageBoundaryTest 核对主源码包路径、公共能力对业务的反向依赖、功能间直接导入和任务领域的平台依赖。它检查显式导入，不能代替编译期模块隔离。当前已落地的入口以 [模块索引](../AGENTS.md) 为准。

## 共享配置与业务存储

`workspace.db` 的任务、步骤、安排、提醒和任务会话由任务模块管理。任务变更与会话回执在同一个 Room 事务中提交。[日记](../app/src/main/java/com/pace/app/feature/diary/README.md)单独使用 `diary.db`，由应用层按需装配，任务模块不感知其内容和日期。

| 共享范围 | 唯一来源 | 功能接入方式 |
| --- | --- | --- |
| 全局主题 | `AppPreferences` 的主题模式和 [PaceTheme](../app/src/main/java/com/pace/app/core/designsystem/PaceTheme.kt) 的配色 | [PaceRoot](../app/src/main/java/com/pace/app/shell/navigation/PaceRoot.kt) 在根界面统一应用。页面读取 MaterialTheme 和 LocalDarkTheme，业务专用颜色留在各自 UI |
| 全局与任务偏好 | `workbench` 偏好文件 | AppPreferences 管理主题和隐境。WorkbenchPreferences 管理任务偏好、精力、执行方式、最近会话和通知权限询问记录。两者的键互不重叠 |
| 模型与凭据 | `models` 偏好文件和 Android Keystore | [ModelSettingsStore](../app/src/main/java/com/pace/app/core/model/ModelSettingsStore.kt) 统一管理地址、模型、思考强度和加密 API Key。功能复用模型传输，不复制密钥或另设配置 |
| 设备时间 | DeviceCalendar | 各功能共用设备时间和时区，各自解释业务日期 |

**日记数据流。** 本地年月日和记录时间在起笔时确定。列表和两级日历从同一份已保存摘要投影，全文按篇读取。草稿与正文分表，保存正文并清除对应草稿使用一个事务。只在用户主动换句时复用模型配置与传输，传入固定指令和空工具列表，不接入任务 Agent 或会话。后续功能也应独立管理业务存储。

**[记账数据流](../app/src/main/java/com/pace/app/feature/ledger/README.md)。** 应用层按需打开独立的 `ledger.db`。手动操作与记账工具从同一账本快照计算变更。模型交互在事务外完成，提交时在 Room 事务内重读并校验，写入受影响行、撤销差异和对话回执。界面从已提交的流水计算日、月和校正后的余额。只有用户发起记账对话或请求绘图时才向模型传递必要内容，数据库和会话不跨功能共享。

### 工作区业务入口

- **工作区业务接口是 UI 与 Agent 读写任务数据的唯一入口。** 任务、步骤、安排、轮次和进度的查询与变更都经过这一接口。两个调用方直接使用业务返回的状态和操作资格，各自负责在界面或工具结果中呈现。
- **业务模块统一解释和执行任务规则。** 它负责查询投影、操作校验和状态变更。UI 把用户操作转换为业务命令，Agent 工具把模型请求转换为同一类业务命令。比如在两页点击勾选和通过 Agent 补勾，都由同一业务规则判断可操作性及目标轮次。
- **数据层实现业务模块所需的持久化接口。** Room 负责读取、映射、状态订阅和事务写入。工作区快照在业务与存储之间传递，UI 和 Agent 通过业务查询获取所需数据。任务规则与模型工具协议由各自的模块解释。
- **预演和实际提交共用业务规则。** 业务模块用同一组命令预演结果，并在确认或直接执行时按最新任务、安排、日期和轮次重新校验。Room 在同一事务内保存工作区变更及对应的会话结果。

### 跨页面 UI 复用

- **同一种内容优先用同一个 Compose 组件。** 今日任务与所有任务的任务卡片共用卡片结构、步骤层级、完成控件、进度和视觉样式。各页面提供展示内容及交互入口，例如今日分区与拖动、所有任务筛选与批量选择。
- **页面差异通过参数或插槽表达。** 有明确交互或布局需要时可以分别实现，并继续复用适用的子组件与主题。修改共同的视觉或交互约定时，同步核对所有相关页面，更新需要分别维护的实现。

## 当前分层与依赖

设置页的更新流程独立于工作区和模型传输。更新 ViewModel 用独立的 OkHttp 请求查询 GitHub 最新正式版，用户确认后下载对应版本的 APK 到私有缓存。校验包名、版本与签名后，通过 FileProvider 临时授予系统安装程序读取权限。无需后台服务。

应用装配由 `PaceApplication` 集中完成，手动创建数据库、仓库、设备日历、设置存储与 Agent 协调器。`MainActivity` 将应用依赖接入 Compose 和 ViewModel。装配及构建入口见[应用说明](../app/README.md)。

`MainActivity` 的启动 ViewModel 创建时读取全局隐境开关。普通启动需要显示隐境时，完成手势前不挂载工作台。进入状态只随当前 Activity 的 ViewModel 保留，配置变化沿用，进程或任务重建时重新判断。提醒入口继续直达任务。

- **UI** 通过 `TodayViewModel` 订阅 `Workspace` 的工作区查询并提交任务命令。今日任务和所有任务共用 `TaskCardItem` 的卡片轮廓、内容和控件，页面负责分组、拖动和筛选。
- **领域** 的 `Workspace` 对外提供查询与写入入口，`WorkspaceView` 统一投影任务、安排与轮次。工作区命令调用 `TaskTree`、`TodayPlan` 和 `RepeatPlan`，预演在 `WorkspaceDraft` 上执行。
- **数据** 的 `RoomWorkspace` 实现领域定义的 `WorkspaceStorage`，提供快照读取、订阅和事务写入。会话数据由 `RoomChatStore` 管理。
- **Agent** 从 `Workspace` 读取业务视图，把模型动作转为工作区命令。确认和直接执行都由 `Workspace` 重验，`RoomChatStore` 负责工作区与会话的事务提交。

源码入口和文件职责见 [AGENTS.md 的模块表](../AGENTS.md#按需阅读)。

## 当前关键数据流

**手动任务操作。** Compose 将操作交给 ViewModel，ViewModel 调用 `Workspace`。`RoomWorkspace` 在事务内读取工作区，交给领域命令计算结果后写入，再经共享查询刷新页面。

**今日已完成。** 工作区在同一写事务中记录设备本地完成日和完成顺序。一次性任务的记录随任务保存，重复任务的记录随对应轮次保存。两类记录共用顺序，取当前最大值加一，不依赖设备时钟的先后。工作区视图将当前轮次和一次性完成记录交给 `TodayPlan`，按实际完成日筛选已完成的顶层任务并倒序展示。撤销沿用任务和轮次的进度重置规则，不改写原安排。

**任务与步骤。** 安排和重复规则由顶层任务持有，步骤随父任务进入队列及轮次。步骤完成记录使用步骤 ID 和父任务应做日，父任务的当轮完成单独计次。两页的复选框与 Agent 工具使用同一轮次资格。

**跨天待推进。** 今日投影从每个普通顶层任务截至设备当天的最新安排读取队列状态。跨天仍使用原记录，显式暂移时写入当日暂移记录，覆盖更早的有效安排。界面和 Agent 读取同一个投影。

**Agent 会话与变更。** 协调器在一轮开始时读取本机执行方式，将其与工作区业务视图和会话上下文交给 Koog Agent。Koog 按模型返回的调用依次执行工具，将回执写入本轮提示并继续请求。界面订阅本轮运行状态，展示等待、思考、工具调用和重试。AI 正文由 UI 层的 Material 3 Markdown 组件渲染，生成中把正文的新增部分交给库增量解析。界面根据请求 ID 将本轮预览与 Room 中的消息关联，保存的完整回复接替预览。模型服务返回的思考文本保留在本轮内存中，轮次结束后释放。

「每次确认」按顶层任务汇总最终差异，作为待确认组随助手回复保存。确认指定版本时，pace 在 Room 事务中重验并应用整组，拒绝只更新卡片状态。「直接执行」在本轮完成后重验并应用所有暂存组，根据已应用的差异生成对话结果。工作区变更、助手消息和请求完成状态在同一事务内提交，任一组失败即回滚本轮写入。旧卡独立保留，确认时校验对应工作区状态。

**提醒。** 顶层任务持有提醒规则和单轮例外。工作区每次变更前按设备时间结算已到点的有效提醒，连同任务和结算时间在同一事务保存。历史依据计划时间生成，独立于通知送达状态。Room 从版本 1 增量升级至版本 2。

提醒调度在互斥锁内重读 Room 已提交的工作区。pace 按提醒 ID 与目标时间区分 PendingIntent，每条规则注册下一次，接收器重读并校验后通知、滚动注册。若保存至首次调度跨过到点分钟，检查最近一分钟未注册且有效的提醒。界面归档不撤回系统仍在延迟的有效提醒。pace 通知通过 MainActivity 打开详情。

用户授权并选择日历后，另由 CalendarDelivery 把同一份工作区的未来提醒交给 Android Calendar Provider。日历独立保存重复规则、例外及开始时提醒，可在 pace 强行停止后继续运行。日历应用负责自己的通知。应用只按包名和安装标记管理本次写入的日程，不读取其他日程正文，不从日历导入任务。日历选择保存在本机偏好中。手动编辑任务保存后等待同步，其他事务在提交后由快照观察者同步，回到前台再次核对。日历操作失败时保留 pace 定时并显示错误。

Agent 通过 `listReminders` 和 `getTask` 读取提醒。规则与例外随任务参与预演差异和确认校验，历史结算不改变任务版本。直接执行时外层会话事务提交后才调度通知。
