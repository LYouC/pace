# 应用外层

[LaunchState](navigation/LaunchState.kt) 处理隐境与提醒目标。[PaceRoot](navigation/PaceRoot.kt) 从应用入口接收依赖，决定何时挂载工作台，提供设置插槽和模型设置弹窗。任务内部路由交给 WorkspaceScreen。接入独立功能时在这里选择入口，避免在任务导航中嵌入其他工作区。

## 入口

[隐境](entrance/HiddenScene.kt) 处理试用与手势，[风景](entrance/SceneArt.kt) 负责绘制。启动风景和设置试用都读取根主题的 LocalDarkTheme。浅色从蒲公英花心拖到太阳，深色从湖中月影拖到月亮，在目标附近松手进入。点划草地或湖水只产生风吹或涟漪效果。试用时显示操作引导，实际启动不显示文字或按钮。读屏用户可通过风景的自定义操作完成同一动作。

启动风景还可反向拖动到关于页，试用不响应。关于页标题位置固定，仅 PACE 连点生效，离开页面、其他位置触摸或超时重计。读屏沿用风景自定义操作和标题点按，普通界面不提供私人内容的提示。日记返回关于页，再返回风景。

LaunchState 对风景、关于、日记、[记账](../feature/ledger/README.md)和工作台互斥选择。日记不进入系统保存状态，切后台或锁屏回到风景，仅日记启用安全窗口。记账只从启动风景向右平拖进入，允许拉回取消，切后台保留当前页。提醒替换当前入口并打开任务。主题和模型设置由外层传入记账。

## 设置与更新

[设置页](settings/SettingsPage.kt) 组合全局开关和任务选项。[模型设置](settings/ModelSettingsPage.kt) 通过 [ViewModel](settings/ModelSettingsViewModel.kt) 测试与保存，不直接读取已保存的 Key。

[GitHubUpdates](update/GitHubUpdates.kt) 查询和下载发布包。[AppUpdateSetting.kt](update/AppUpdateSetting.kt) 展示当前版本。手动检查后区分已是最新版、发现新版、网络访问失败和其他错误。下载期间在弹窗显示进度和百分比，可随时取消，下载失败可直接重试。[AppUpdateViewModel.kt](update/AppUpdateViewModel.kt) 校验安装包并保留待授权的安装信息，返回后继续安装，缓存被清理时可重新下载。

验证冷启动、提醒跳转、进入全局设置与关闭模型弹窗用 HiddenSceneTest，版本比较和下载用 GitHubUpdatesTest、AppUpdateTest。
