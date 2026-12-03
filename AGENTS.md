# pace 开发指南

## 项目目标

将竖版原型移植为本地优先的 pace Android 应用，让用户在离线工作区维护和推进任务，并在主动发起对话时借助 Agent 拆分任务、协调安排和记录停点。

运行基线为 Android 17。首版范围由[产品需求](息序安卓开发交接/01-产品与规则/01-产品需求.md)定义，交接包中的历史名称对应 Android 应用 pace。任务、日期、进度和变更授权按交接验收用例核对。

## 工作流程

1. 先读本文件、[PLAN.md](PLAN.md) 和 [PROGRESS.md](PROGRESS.md)，再按下面的模块表定位相关 README 和源码。
2. 涉及任务树、日期或进度时读[专项规则](息序安卓开发交接/01-产品与规则/03-重复轮次、步骤、进度与跨天任务.md)。界面改动读[页面与交互](息序安卓开发交接/02-界面与交互/01-页面与交互.md)和[视觉规范](息序安卓开发交接/02-界面与交互/02-视觉规范.md)。模型与授权改动读[Agent 设计](息序安卓开发交接/03-技术设计/02-Agent设计.md)。
3. 需求不明确时可以直接提问，问清楚再动手。说明需要决定的行为、验收结果和推荐选项。
4. 完成改动后同步计划、进度和受影响模块的 README。提交前核对文档、代码与实际验证结果一致。

## 架构与模块

单个 Gradle 模块 `:app`，以 Compose 界面和 ViewModel 读取工作区状态。纯 Kotlin 领域逻辑处理业务规则，数据层提供工作区，Agent 从同一领域规则校验变更。应用级容器组装这些依赖。当前存储和传输分别为内存工作区和假模型。

| 模块 | 入口与文件索引 | 职责 |
| --- | --- | --- |
| 应用装配 | [app/README.md](app/README.md) | Gradle、应用入口、应用级依赖 |
| UI | [ui/README.md](app/src/main/java/com/pace/app/ui/README.md) | Compose 界面、预览、页面状态 |
| 领域 | [domain/README.md](app/src/main/java/com/pace/app/domain/README.md) | 设备本地日期和纯业务规则 |
| 数据 | [data/README.md](app/src/main/java/com/pace/app/data/README.md) | 工作区读写边界及实现 |
| Agent | [agent/README.md](app/src/main/java/com/pace/app/agent/README.md) | 模型传输边界，后续承载请求协调 |

用户可见文案称「步骤」。一次性任务预计日期、今日安排和重复应做日分别建模。模型 Key 由传输侧的凭据存储管理，工作区和测试使用虚构数据。

## 文档地图

| 文档 | 用途 | 更新时机 |
| --- | --- | --- |
| AGENTS.md | 入口、职责与工作约定 | 架构、模块或约定变化时 |
| [PLAN.md](PLAN.md) | 当前架构和分阶段交付、验收 | 计划调整或功能落地时 |
| [PROGRESS.md](PROGRESS.md) | 当前断点、验证结果和下一步 | 每完成一步时覆盖更新 |
| 模块 README | 文件级职责、接口、数据流 | 文件或职责变化时 |
| [原型交接包](息序安卓开发交接/README.md) | 产品规则、原型证据和验收用例 | 正式产品行为或验收口径经确认发生变化时 |
