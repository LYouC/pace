# 当前断点

v1.0.0（14）以任务、日记和记账作为个人生活助手的三项基础功能。[项目首页](README.md)已补充隐境手势、离线用法和模型数据边界。相较上版，日记卡片显示日期、星期和时间，摘要最多三行。

- 本地 Debug、未签名 Release 构建通过。aapt 核对两份 APK 的包名为 `com.pace.app`，版本为 1.0.0（14），最低和目标 API 均为 37。上版 v0.15.0 的安装版本号为 13。
- GitHubUpdatesTest 和 DiaryCalendarTest 共 7 项 JVM 测试通过，无跳过。已核对文档相对链接和章节锚点。本次未重跑设备测试或完整 Lint，上次 Lint 有 8 个警告，含依赖库部分检查无法执行。
- 正式签名、验签与上传由[标签工作流](https://github.com/LYouC/pace/actions/workflows/release-apk.yml)执行，产物见 [GitHub Releases](https://github.com/LYouC/pace/releases)。

未覆盖真机触感、TalkBack、物理锁屏及系统最近任务视觉检查、实际通知送达、真实模型及正式签名递增版本覆盖。隐境不提供身份验证或库加密。日记暂存写入失败时，内存中的未落盘文字仍有进程回收风险。
