# PACE 当前计划

本阶段交付 Android 17 上的[本机日记](app/src/main/java/com/pace/app/feature/diary/README.md)，沿用单个 `:app`、主题、设备时间和模型传输。任务入口与工作区数据保持独立。

1. 已完成。独立存储记录和草稿，验证本地日期规则和问候请求隔离。
2. 已完成。通过启动隐境进入，提供双主题写作、阅读、补写、月历与年历。已验证后台保护、返回路径和提醒直达。
3. 已完成本地[回归](docs/TESTING.md)、评审和 v0.14.0（12）产物核对。标签触发签名发布，结果以 GitHub Actions 为准。未结项见[断点](PROGRESS.md)。

[任务工作区](app/src/main/java/com/pace/app/feature/task/ui/README.md)的三个主页统一保留底栏右端的对话入口，切换到设置页时四个按钮不移位。暂不支持通过对话修改设置。

当前发布基线为 v0.14.0（12）。发布步骤与签名见 [应用说明](app/README.md)。
