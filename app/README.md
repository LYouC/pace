# pace Android 应用

Android Studio 打开工程根目录，使用 Android 17 SDK 和 Gradle Wrapper。详细验收范围见 [PLAN.md](../PLAN.md)，当前进度见 [PROGRESS.md](../PROGRESS.md)。

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug
.\gradlew.bat :app:testDebugUnitTest --tests 'com.pace.app.TaskTreeTest'
```

按改动指定 JVM 测试类。只有 AI 模块或 AI 调用的工具发生变化时才运行 Agent 测试。Room 设备测试可在隔离的 API 37 测试机上用 `-Pandroid.testInstrumentationRunnerArguments.class=com.pace.app.RoomAcceptanceTest` 限定 `:app:connectedDebugAndroidTest` 的范围。设备测试运行器可能清理测试安装。

## Release 签名

在发布环境设置 `PACE_RELEASE_KEYSTORE`、`PACE_RELEASE_STORE_PASSWORD`、`PACE_RELEASE_KEY_ALIAS` 和 `PACE_RELEASE_KEY_PASSWORD`。密钥库路径相对于工程根目录，也可用绝对路径。配置齐备时 `:app:assembleRelease` 和 `:app:bundleRelease` 生成签名 APK 和 AAB。四项全空时生成未签名产物，缺项时报变量名。

## 装配

- [PaceApplication.kt](src/main/java/com/pace/app/PaceApplication.kt) 装配 Room、设备日期、工作区、模型设置和 Agent。
- [MainActivity.kt](src/main/java/com/pace/app/MainActivity.kt) 接入 Compose、系统栏及 ViewModel。
- [AndroidManifest.xml](src/main/AndroidManifest.xml) 声明启动入口、网络和备份配置。

真实服务从「设置 → 模型设置」配置。模型设置位于应用私有偏好。需要覆盖数据库或清除应用数据的测试使用独立测试机。
