# PACE 当前计划

本阶段交付 Android 17 上的[本机记账](app/src/main/java/com/pace/app/feature/ledger/README.md)。沿用单个 `:app`、全局主题和模型传输。

1. 已完成独立账本，验证跨月收支、分类标签、校正后余额及成组撤销。
2. 已接入按需查询和直接记账的 Koog 对话，支持本机会话和自绘图标。
3. 已完成隐境右拖、手动录入、日历筛选、历史统计、设置与对话，验证后台恢复和窄屏交互。
4. 评审问题已修复并复测，待核对发布包与标签。首版不做自动查重、导入、截图识别、分账户和主动建议。

[任务工作区](app/src/main/java/com/pace/app/feature/task/ui/README.md)的三个主页统一保留底栏右端的对话入口，切换到设置页时四个按钮不移位。暂不支持通过对话修改设置。

当前发布基线为 v0.14.0（12）[本机日记](app/src/main/java/com/pace/app/feature/diary/README.md)。发布步骤与签名见[应用说明](app/README.md)，未结项见[断点](PROGRESS.md)。
