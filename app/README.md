# pace Android 应用

在 Android Studio 打开包含 `settings.gradle.kts` 的工程根目录。由 Gradle Wrapper 管理 Gradle 版本，Android 17 SDK 用于构建与运行。

在 PowerShell 从工程根目录构建和运行本地测试：

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

| 文件或目录 | 职责 |
| --- | --- |
| [build.gradle.kts](build.gradle.kts) | Android 版本、应用标识与模块依赖 |
| [AndroidManifest.xml](src/main/AndroidManifest.xml) | Application、启动 Activity 与应用标签 |
| [strings.xml](src/main/res/values/strings.xml) | 应用名及今日空态文案 |
| [PaceApplication.kt](src/main/java/com/pace/app/PaceApplication.kt) | 进程级容器的生命周期 |
| [AppContainer.kt](src/main/java/com/pace/app/AppContainer.kt) | 装配工作区、日期与模型传输 |
| [MainActivity.kt](src/main/java/com/pace/app/MainActivity.kt) | 系统安全区入口与 Compose、ViewModel 装配 |
| [AppContainerTest.kt](src/test/java/com/pace/app/AppContainerTest.kt) | 空工作区、时区变化、假流式传输的 JVM 验证 |

系统从 Manifest 启动 MainActivity。Activity 将应用级容器中的依赖交给 UI。分别进入 [UI](src/main/java/com/pace/app/ui/README.md)、[领域](src/main/java/com/pace/app/domain/README.md)、[数据](src/main/java/com/pace/app/data/README.md) 和 [Agent](src/main/java/com/pace/app/agent/README.md) 查看接口。
