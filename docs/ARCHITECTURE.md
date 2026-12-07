# pace 技术架构

pace 是本地优先的原生 Android 应用，运行基线为 Android 17（API 37）。任务、安排、进度和会话保存在设备上，日常任务操作可离线完成。网络调用用于用户主动发起的模型交互。

## 技术选型

| 范围 | 当前方案 |
| --- | --- |
| 构建与语言 | Kotlin、Gradle Wrapper、Android Gradle Plugin。应用在单个 Gradle 模块 `:app` 中按包分层。 |
| 界面与状态 | 单 Activity，Jetpack Compose 与 Material 3 构建界面，Navigation Compose 管理页面导航。AndroidX ViewModel、Kotlin 协程和 `StateFlow` 驱动页面状态。 |
| 任务与会话存储 | Room 管理本机 SQLite 数据库 `pace.db`，通过 KSP 生成代码。工作区、会话、消息、草稿和调整卡共用数据库，关联写入通过事务完成。 |
| 偏好与凭据 | `SharedPreferences` 分开保存工作台偏好和模型配置。API Key 用 Android Keystore 中的密钥加密后存入应用私有偏好，凭据文件排除在云备份和设备传输之外。 |
| Agent 与模型 | 应用内 Kotlin 代码协调会话、上下文、工具和授权。OkHttp 连接用户配置的 HTTPS 服务，使用 OpenAI 兼容的 Chat Completions 接口和流式响应。协议 JSON 使用 `kotlinx.serialization.json`，调试构建支持假传输。 |

SDK 和依赖声明见 [app/build.gradle.kts](../app/build.gradle.kts)，库版本见 [Gradle 版本目录](../gradle/libs.versions.toml)。

## 分层与依赖

应用装配由 `PaceApplication` 集中完成，手动创建数据库、仓库、设备日历、设置存储与 Agent 协调器。`MainActivity` 将应用依赖接入 Compose 和 ViewModel。装配及构建入口见[应用说明](../app/README.md)。

- **UI** 通过 ViewModel 读取工作区状态并提交操作。导航、草稿和交互反馈由 UI 管理，任务与会话操作交给工作区仓库或 Agent 协调器。
- **领域** 使用纯 Kotlin 表达任务树、预计日期、今日安排、重复轮次和进度，设备日期通过 `WorkspaceCalendar` 提供。UI 操作和 Agent 命令复用同一套业务计算。
- **数据** 通过 `WorkspaceRepository` 暴露工作区快照与任务写入入口。Room 实现负责事务、持久化及发布最新状态。会话由 `RoomChatStore` 管理。
- **Agent** 读取工作区和会话，组织模型请求并预演工具动作。Agent 依赖数据层读取和提交，数据层在落库时调用 Agent 命令校验，再复用领域规则。

源码入口和文件职责见 [AGENTS.md 的模块表](../AGENTS.md#架构与模块)。

## 关键数据流

**手动任务操作。** Compose 将操作交给 ViewModel，ViewModel 调用仓库。仓库在事务内读取当前工作区、执行领域规则并写入结果，再通过状态流更新页面。

**跨天待推进。** 今日投影从每个普通任务截至设备当天的最新安排读取队列状态。跨天仍使用原记录，显式暂移时写入当日暂移记录，覆盖更早的有效安排。界面和 Agent 读取同一个投影。

**Agent 会话与变更。** 用户发起请求后，协调器读取工作区快照和会话上下文，驱动有限的工具循环。模型返回的任务动作先经本地解析、授权校验和快照预演。允许直接执行的命令随本轮结果提交，需要确认的变更存为调整卡。用户接受时重新校验当前状态，相关任务变更和会话回执通过同一 Room 事务提交。
