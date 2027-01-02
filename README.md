<p align="center">
  <img src="docs/assets/pace-icon.svg" width="128" alt="pace logo">
</p>

<h1 align="center">pace</h1>

pace 是一款本地优先的 Android 任务管理应用。用「今日任务」安排眼下要推进的事，用「所有任务」管理完整的任务树。需要拆分任务、调整安排或记录停点时，可以主动打开 Agent 对话。

**[下载最新 APK](https://github.com/LYouC/pace/releases/latest/download/pace.apk)** · [查看历史版本](https://github.com/LYouC/pace/releases)

需要 Android 17（API 37）或更新版本。

## 功能

- **今日任务**按「待推进」「今日已完成」「近期任务」分区。当天在任何页面完成的整项任务都会出现在「今日已完成」，最近完成的排在最前。点标题可折叠，点勾选框可恢复任务。之前排入且未完成的一次性任务继续留在待推进，并标出排入日期。
- **所有任务与详情**支持搜索和筛选，管理任务、步骤、预计日期和进度。
- **重复任务**按轮次记录完成情况，支持补勾、查看历史、暂移和跳过。
- **Agent 对话**可按需协助拆分任务、协调安排和记录停点。默认先用调整卡确认改动，也可在设置中选「直接执行」，完成后在对话里查看结果。

工作区保存在设备上，日常任务管理支持离线使用。Agent 需要联网，在「设置 → 模型设置」中填写服务地址、模型名和 API Key。

当前源码使用新的本地数据库。从使用旧库的版本升级到此版本时，任务和会话从空白开始，旧库不会自动导入。

## 本地构建

用 Android Studio 打开仓库根目录，安装 Android 17 SDK 和 JDK 25，然后使用仓库自带的 Gradle Wrapper。

```powershell
.\gradlew.bat :app:assembleDebug
```

macOS 或 Linux 使用 `./gradlew :app:assembleDebug`。构建产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

[构建与签名](app/README.md) · [架构设计](docs/ARCHITECTURE.md) · [实施计划](PLAN.md) · [当前进度](PROGRESS.md)

## 发布 APK

在 GitHub [配置发布签名](app/README.md#github-actions-发布)后，从包含发布工作流的提交创建并推送 `v*` 标签。版本号取自 [app/build.gradle.kts](app/build.gradle.kts)，发布新版前更新 `versionName` 并递增 `versionCode`。

```sh
git tag -a v0.15.0 -m "pace 0.15.0"
git push --atomic origin main refs/tags/v0.15.0
```

在 [Actions](https://github.com/LYouC/pace/actions) 查看构建进度。发布成功后，首页的下载链接会指向最新 Release 中的 `pace.apk`。
