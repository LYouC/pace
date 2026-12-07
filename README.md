# pace

pace 是一款本地优先的 Android 任务管理应用。用「今日」安排眼下要推进的事，用「总表」管理完整的任务树。需要拆分任务、调整安排或记录停点时，可以主动打开 Agent 对话。

**[下载最新 APK](https://github.com/LYouC/pace/releases/latest/download/pace.apk)** · [查看历史版本](https://github.com/LYouC/pace/releases)

需要 Android 17（API 37）或更新版本。下载入口在首次发布成功后可用。

## 功能

- **今日**汇总待推进、近期和今日已完成的任务，也可以从历史待处理重新安排任务。
- **总表与详情**支持搜索和筛选，管理任务、步骤、预计日期和进度。
- **重复任务**按轮次记录完成情况，支持补勾、查看历史、暂移和跳过。
- **Agent 对话**可按需协助拆分任务、协调安排和记录停点。需要确认的变更会先显示在调整卡中。

工作区保存在设备上，日常任务管理支持离线使用。Agent 需要联网，在「设置 → 模型设置」中填写服务地址、模型名和 API Key。

## 本地构建

用 Android Studio 打开仓库根目录，安装 Android 17 SDK 和 JDK 25，然后使用仓库自带的 Gradle Wrapper。

```powershell
.\gradlew.bat :app:assembleDebug
```

macOS 或 Linux 使用 `./gradlew :app:assembleDebug`。构建产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

[构建与签名](app/README.md) · [架构设计](docs/ARCHITECTURE.md) · [实施计划](PLAN.md) · [当前进度](PROGRESS.md)
