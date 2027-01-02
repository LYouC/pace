# 当前断点

[任务工作区](app/src/main/java/com/pace/app/feature/task/ui/README.md)三个主页的底栏已统一。切到设置页时四个按钮保持原位，可打开现有任务对话，关闭后仍在设置页。未增加通过对话修改设置的能力。

- Debug 与测试 APK 构建通过，任务展示和详情草稿 9 项 JVM 测试通过。API 37 常规屏通过底栏、模型设置弹窗、启动和提醒跳转 4 项界面测试。未改 Agent 模块，未运行 Agent 测试。
- 底栏用例在旧版复现了设置页缺少对话入口。修复后在常规浅色和 320 dp 深色、1.5 倍字号下均通过，已对照截图并在设置页验证拖出、停靠和键盘避让。

v0.14.0（12）本机日记开发和发布构建已完成。见[模块说明](app/src/main/java/com/pace/app/feature/diary/README.md)和[发布流程](app/README.md#github-actions-发布)。

- 本地 Release 未签名 APK 已用 aapt 核对包名 com.pace.app、版本 0.14.0（12）、最低及目标 API 37。正式签名、验签和上传由标签工作流执行。
- Debug 和测试 APK 构建通过。JVM 日期、问候 HTTPS 桩、包边界和 GitHub 更新 10/10 通过。隔离 API 37 浅色 HiddenSceneTest、DiaryDatabaseTest、PreferencesTest 共 13/13 通过，深色 320 dp、1.5 倍字号复跑四条日记路径 4/4 通过。未修改任务 Agent，未运行 Agent 测试。
- 已完成一轮评审，修复暂存失败后找回原文、退出动画重复保存和删除后重读旧记录。写入失败、重试和过期操作有数据库回归用例。Lint Debug 为 0 错误、8 个已有警告，含依赖库部分 Lint 检查无法执行。
- 未覆盖真机触感、TalkBack、物理锁屏及系统最近任务视觉检查、实际通知送达、真实模型及正式签名递增版本覆盖。隐藏入口不提供身份验证或库加密。暂存写入失败时，内存中的未落盘文字仍有进程回收风险。
