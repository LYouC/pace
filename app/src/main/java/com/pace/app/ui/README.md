# UI

界面通过 ViewModel 订阅工作区业务视图并提交任务命令。按已确认的需求核对页面交互和视觉表现。

| 文件 | 职责 |
| --- | --- |
| [WorkspaceScreen.kt](WorkspaceScreen.kt) 和 [PaceTheme.kt](PaceTheme.kt) | 主导航、详情返回、模型设置入口、Agent 悬浮球和主题 |
| [TodayViewModel.kt](TodayViewModel.kt) 和 [SkipTodayActions.kt](SkipTodayActions.kt) | 工作区投影、列表命令、跳过及限时撤销 |
| [TaskPages.kt](TaskPages.kt) 和 [TodayDrag.kt](TodayDrag.kt) | 今日分区、总表筛选、分支卡片、进度和跨区拖动 |
| [TaskCardBranches.kt](TaskCardBranches.kt) | 今日和总表的可见任务分组、缩进和父子连线 |
| [DetailPages.kt](DetailPages.kt) 和 [TaskDetailControls.kt](TaskDetailControls.kt) | 紧凑任务表单、日期、设置和数据说明 |
| [TaskDetailDraft.kt](TaskDetailDraft.kt) 和 [ModelSettingsViewModel.kt](ModelSettingsViewModel.kt) | 写入回执、转屏恢复和任务草稿合并 |
| [AgentSheet.kt](AgentSheet.kt) | 对话抽屉、草稿、历史、上下文和成组调整卡 |

返回列表时恢复筛选和原任务位置。表单校验错误就近显示，写入失败保留草稿。跨区拖动与菜单共用命令。进度、逾期与轮次提供完整读屏信息。应用内数据说明涵盖本机存储、共享内容及删除入口。

任务详情保留固定返回栏，步骤与字段在栏下滚动。新增入口只出现在顶层任务详情，添加一级步骤时直接聚焦并打开软键盘。旧版已保存的嵌套记录仍可进入详情编辑。日期在空间充足时同行，窄宽或大字号时上下显示，并使用 Android 日期选择器。

今日卡片用描边区分聚焦组，重复类型显示在名称旁。列表预计日期用短日期显示，并为读屏提供完整日期与逾期语义。完成控件、任务名称和更多菜单各自可点按。总表搜索可单独清空，筛选在大字号时分行，悬浮球在软键盘打开时让出输入空间。

今日首页只展示待推进与近期任务。跨天项在共享任务卡的日期行标出原排入日期，完成项可在所有任务查看和恢复。

今日各分区和所有任务共用任务卡片的轮廓、内容、完成控件和树线。从父任务完成控件下方跨过进度区，沿可见步骤延续，在最后一个步骤处转弯收尾。详情从任务名称图标下方出线，使用同样的圆角收尾。筛选隐藏直接上级时，匹配的步骤独立显示并标明上级。

设置和对话历史使用同主题的描边卡片。对话抽屉的消息区独立滚动，快捷语句支持横向滑动。整组变更共用一对确认／拒绝按钮，每个任务展示自己的最终差异。键盘打开时输入区和发送动作同行，标题栏避开状态栏。模型表单可用软键盘逐项切换，API Key 保持遮蔽。
