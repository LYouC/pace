# 公共能力

全局配置与功能数据的分工见[共享配置与业务存储](../../../../../../../../docs/ARCHITECTURE.md#共享配置与业务存储)。只依赖平台和基础库。禁止引用具体功能、入口或数据库。由应用装配传入所需状态。读取下表相关的一行即可。

| 范围 | 入口与约束 | 验证 |
| --- | --- | --- |
| 视觉 | [PaceTheme](designsystem/PaceTheme.kt) 统一计算明暗模式。组件读取 LocalDarkTheme，不按颜色亮度推测主题。[标题和间距](designsystem/Headings.kt)、[选项菜单](designsystem/ChoiceMenu.kt)、[表单行](designsystem/DetailRows.kt) 和 [湖景](designsystem/Landscape.kt) 由设置与任务共用。重要性和任务分支留在任务 UI | 浅深主题和窄屏 |
| 偏好 | [AppPreferences](preferences/AppPreferences.kt) 持有主题与隐境，沿用 workbench 文件的既有键。仅应用层负责切换系统主题 | 偏好重开、隐境冷启动 |
| 时间 | [DeviceCalendar](time/DeviceCalendar.kt) 同次采样本地日期、时区和距次日时间，不解释工作日或任务轮次 | DeviceCalendarTest |
| 模型 | [模型配置和传输](model/README.md) 管理凭据和 Koog 流式请求，无会话、任务或工具注册逻辑 | 配置重开，协议和流式回归 |
