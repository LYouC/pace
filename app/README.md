# pace Android 应用

Android Studio 打开工程根目录，使用 Android 17 SDK 和 Gradle Wrapper。Gradle Daemon 使用 [JDK 25](../gradle/gradle-daemon-jvm.properties)。[版本目录](../gradle/libs.versions.toml)统一管理 Kotlin、Compose 和 Serialization 编译插件、KSP 与 Compose BOM。验收范围见 [PLAN.md](../PLAN.md)，当前断点见 [PROGRESS.md](../PROGRESS.md)。

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug
.\gradlew.bat :app:testDebugUnitTest --tests 'com.pace.app.feature.task.domain.TaskTreeTest'
```

按[验证指南](../docs/TESTING.md)指定 JVM 测试类。包边界测试为 `com.pace.app.PackageBoundaryTest`。仅在改动 Agent 模块时运行 Agent 测试。隔离的 API 37 测试机可用 `-Pandroid.testInstrumentationRunnerArguments.class` 限定 `:app:connectedDebugAndroidTest` 的范围。`com.pace.app.feature.task.data.RoomAcceptanceTest` 验证数据库，`com.pace.app.feature.task.ui.ReplyMarkdownTest` 检查加粗和代码围栏跨分片的排版，以及重开会话后的正文和系统复制。设备测试运行器可能清理测试安装。

应用使用 Room 数据库 `workspace.db`。版本 1 升级到版本 2 保留工作区和会话，不读取、迁移或删除旧 `pace.db`。全局和任务偏好分开读写同一 workbench 文件，模型凭据独立存储。见[公共能力](src/main/java/com/pace/app/core/README.md)。用 `RoomAcceptanceTest` 核对新库写入、重开后完成顺序和撤销。

## 隐境

在「设置 → 工作台 → 隐境」完成试用后，下次普通启动先显示风景。任务、日记和记账的手势见[首次使用说明](../README.md#第一次使用)。从最近任务划走后重开、系统回收进程后重建都会重新显示。工作台正常切换应用、锁屏和旋转不打断使用，通知仍可直达任务。隐境不提供身份验证。[日记](src/main/java/com/pace/app/feature/diary/README.md)单独限制截屏和最近任务预览，离开前台需重新进入。

[本机记账](src/main/java/com/pace/app/feature/ledger/README.md)从启动风景的花心或月影向右平拖进入，后台恢复保留页面。独立使用 `ledger.db`，无需配置模型即可使用手动记账和本地统计。

用 `com.pace.app.shell.entrance.HiddenSceneTest` 验证启动、拖动和提醒直达详情。测试使用虚构数据，结束时删除并还原开关。

## 应用内更新

在设置底部点「检查更新」，通过 GitHub Releases 的 latest 接口读取 `LYouC/pace` 最新正式版。标签使用 `v主版本.次版本.修订号`，附件为 `pace.apk`。应用只在用户选择更新后下载该标签的附件。首次安装可能需要在系统设置里允许 pace 安装应用。

[GitHubUpdates.kt](src/main/java/com/pace/app/shell/update/GitHubUpdates.kt) 按数字比较版本，下载固定标签的附件并核对大小。用 `com.pace.app.shell.update.GitHubUpdatesTest` 验证版本、下载与错误分类，用 `com.pace.app.shell.update.AppUpdateTest` 验证弹窗、重试、取消和授权恢复。覆盖测试使用相同发布签名、递增的安装版本号和虚构数据。Debug 包与正式包签名不同，不能相互覆盖。

## Release 签名

在发布环境设置 `PACE_RELEASE_KEYSTORE`、`PACE_RELEASE_STORE_PASSWORD`、`PACE_RELEASE_KEY_ALIAS` 和 `PACE_RELEASE_KEY_PASSWORD`。密钥库路径相对于工程根目录，也可用绝对路径。配置齐备时 `:app:assembleRelease` 和 `:app:bundleRelease` 生成签名 APK 和 AAB。四项全空时生成未签名产物，缺项时报变量名。

### GitHub Actions 发布

`v1.0.0` 使用安装版本号 14。相较 `v0.15.0`（13），日记摘要卡片增加星期和时间，摘要最多三行。任务、日记和账本的数据库版本均未变化，继续使用同一把发布密钥。覆盖安装检查见[验证指南](../docs/TESTING.md#验收)。

`v0.14.0` 使用安装版本号 12，新增本机日记。沿用发布签名和任务数据库版本，首次进入日记时独立建库。覆盖安装后核对工作台、提醒、主题和隐境偏好。

`v0.13.0` 使用安装版本号 11，沿用发布签名和工作区数据库版本。首次从旧版手动覆盖安装，之后可在设置页底部检查更新。本版还新增隐境并调整对话抽屉高度。

`v0.12.0` 使用安装版本号 10，沿用发布签名和工作区数据库版本。从「待推进」加号新建任务时默认预填今天，保存后自动加入待推进。

`v0.11.0` 使用安装版本号 9，沿用发布签名和工作区数据库版本。升级后默认保留 pace 提醒，可在「设置 → 任务提醒」选择手机日历。

`v0.10.0` 使用安装版本号 8，沿用 `v0.9.0` 的发布签名和工作区数据库版本。

`v0.9.0` 使用安装版本号 7。由 `v0.8.0` 升级时沿用发布签名，首次打开应用会自动升级工作区数据库。

打标签前先运行 `./gradlew :app:assembleRelease`，用 Android SDK Build Tools 的 `aapt dump badging <APK 路径>` 核对产物中的 `versionName` 和 `versionCode`。工作流使用标签所指提交的 [app/build.gradle.kts](build.gradle.kts) 中的版本配置。

在仓库的 **Settings → Secrets and variables → Actions** 中添加以下 Repository secrets。沿用同一把发布签名密钥以支持覆盖安装。安装包签名不负责数据库迁移。

| Secret | 值 |
| --- | --- |
| `PACE_RELEASE_KEYSTORE_BASE64` | 发布密钥库文件的 Base64 编码 |
| `PACE_RELEASE_STORE_PASSWORD` | 密钥库密码 |
| `PACE_RELEASE_KEY_ALIAS` | 发布签名密钥别名 |
| `PACE_RELEASE_KEY_PASSWORD` | 发布签名密钥密码 |

在 PowerShell 中可把现有密钥库编码到剪贴板，再粘贴到对应的 Secret。

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes('C:\path\to\pace-release.jks')) | Set-Clipboard
```

更新 `versionName` 并递增 `versionCode`，核对 APK 后提交。以下以 `v1.0.0` 为例，标签应与本次构建的版本名一致。

```sh
git tag -a v1.0.0 -m "pace 1.0.0"
git push --atomic origin main refs/tags/v1.0.0
```

[发布工作流](../.github/workflows/release-apk.yml)在收到 `v*` 标签时运行。它把密钥库解码到运行器的临时文件，使用现有 Release 签名配置构建并验签，然后上传 `pace.apk`。缺少任一签名 Secret 会终止发布。在 [Actions](https://github.com/LYouC/pace/actions/workflows/release-apk.yml) 查看进度，发布成功后核对[首页下载链接](../README.md)指向的版本和附件。

如标签已推送但没有运行记录，在 GitHub 的 **Actions → 发布 Android APK → Run workflow** 中选择 `main`，填写已有标签。工作流会检出该标签对应的提交并构建。

GitHub 运行器用 Gradle 初始化脚本指定 Maven Central、Google Maven 和 Gradle Plugin Portal。该配置也适用于从已有标签补发。

## 装配

- 应用图标以[品牌 SVG](../docs/assets/pace-icon.svg)为源稿。Android 启动器使用相同标记的[自适应图标](src/main/res/mipmap-anydpi-v26/ic_launcher.xml)，其前景也用于系统主题着色。更新图标时同步 SVG 和 Android 矢量资源。
- [PaceApplication.kt](src/main/java/com/pace/app/PaceApplication.kt) 装配 Room、设备日期、工作区、模型设置和 Agent。
- [MainActivity.kt](src/main/java/com/pace/app/MainActivity.kt) 接入 Compose 与系统栏。[应用外层](src/main/java/com/pace/app/shell/README.md) 挂载[任务工作区](src/main/java/com/pace/app/feature/task/README.md)。
- [AndroidManifest.xml](src/main/AndroidManifest.xml) 声明启动入口、网络和备份配置。

真实服务从「设置 → 模型设置」配置。显式设置 `PACE_TEST_LIVE_AGENT=1` 后可运行 `AgentLiveServiceTest`，它使用 Git 忽略的 `.env.agent.local` 和虚构任务验证普通问答、新增重要任务与成组提案。新增任务用例在空的内存工作区确认提案，检查标题、截止日、重要性和完成状态。模型设置位于应用私有偏好。需要覆盖数据库或清除应用数据的测试使用独立测试机。

本地用 `AgentProtocolTest` 通过 HTTPS 模型桩验证 Koog 生成的工具 Schema、任务字段预演、思考分片和请求重试。在隔离 API 37 模拟器上以 `com.pace.app.feature.task.agent.AgentRecoveryTest` 限定设备测试，核对思考栏折叠与展开、取消后的清理、恢复、提案确认，以及直接执行的结果、旧卡和事务回滚。

## 本地提醒

[ReminderNotifications.kt](src/main/java/com/pace/app/feature/task/reminder/ReminderNotifications.kt) 默认通过普通 AlarmManager 定时和非导出接收器发送「任务提醒」。点击 pace 通知进入任务详情。系统可能延迟提醒，强行停止会撤销本应用定时。

在「设置 → 任务提醒」授权并选择可写日历，可同时由手机日历提醒。请先确认所选日历能独立发通知。两边开启时可能有两条通知。任务标题、时间与重复规则可能随所选日历同步或共享。请在 pace 修改，卸载前先停用日历提醒并确认日程已清理。撤销权限时旧日程可能留在日历中，恢复权限后回到应用重试。

[CalendarDelivery.kt](src/main/java/com/pace/app/feature/task/reminder/CalendarDelivery.kt) 管理选择、权限与错误状态。[CalendarStore.kt](src/main/java/com/pace/app/feature/task/reminder/CalendarStore.kt) 按本次安装标记核对日程及提醒，批量写入后回读。可在隔离设备授予日历读写和通知权限，运行 CalendarStoreTest、ReminderNotificationTest，再用可独立通知的日历验证强停 pace 后的真实通知。日程写入和广播触发都不能单独证明通知已经发出。
