# 原型复核记录

2026-12-03 运行 Electron `0.2.0`。读到的渲染实现包含两页按预计结束日期标红的工作区改动，随后提交为 `c4543c6`。原型使用隔离的临时 SQLite 工作区；截图中的任务、会话、卡片与模型服务配置是虚构示例。

## 本次实测

| 验证 | 结果 |
| --- | --- |
| `npm run build` | 通过类型检查、Vite 界面构建、Electron 主进程及 preload 构建。构建中 Rollup 移除了第三方 Zod 的两处注解，最终构建成功。 |
| `node tests/portrait.desktop.mjs` | 通过。真实 Electron 窗口验证三个导航入口、详情与焦点恢复、日期分区、鼠标和模拟触控跨区拖动、悬浮球、抽屉、主题与窄宽窗口。 |
| `node tests/today.desktop.mjs` | 通过。验证聚焦置顶、队列顺序、已安排与未安排任务的完成及恢复、两种主题和窄窗。 |
| `node tests/task-fields.desktop.mjs` | 通过。验证表单、父子任务、组合筛选、两页入队、两种主题下的逾期显示、重启恢复及窄屏布局。 |
| `node tests/recurrence.desktop.mjs` | 通过。验证轮次日期、历史、重开、跳过撤销和进度。脚本含使用预存方案的卡片接受场景。 |
| 五个定向离线文件 | 54 项通过。运行 `node --import tsx --test tests/task-fields.test.ts tests/progress.test.ts tests/recurrence.test.ts tests/recurrence-storage.test.ts tests/styles.test.ts`。 |
| 交接截图路径 | 真实窗口中操作能量选择、详情、保存主题、设置弹窗、对话抽屉、历史与草稿恢复；预存调整卡用于核对显示。主视图按 440×860px 采集，补充 320×780px 抽屉。 |

验证命令在原型仓库根目录执行。Electron 测试读取各自的临时工作区。当前记录不包含新一轮真实模型、Android 真机、安装程序或长期负载验证；移动手势证据来自 Electron 模拟触控。

## 截图目录

| 场景 | 可核对的内容 |
| --- | --- |
| [01 · 今日空状态](截图/01-今日空状态-浅色.png) | 首屏、新建入口、能量未设置和导航。 |
| [02 · 今日分区浅色](截图/02-今日分区-浅色.png) · [03 · 今日分区深色](截图/03-今日分区-深色.png) | 能量、聚焦父任务、压缩子项、近期、今日完成区和悬浮球。不同截图中完成区分别为展开与折叠。 |
| [04 · 所有任务](截图/04-所有任务-浅色.png) | 搜索、筛选、计数、父子分支、逾期色、四档重要性和重复进度。 |
| [05 · 任务详情](截图/05-任务详情-浅色.png) | 返回、同排日期、任务树、说明、父任务进度和保存。 |
| [06 · 设置](截图/06-设置-深色.png) · [07 · 模型设置](截图/07-模型设置-深色.png) | 明确偏好、主题保存反馈和模型配置表单。 |
| [08 · Agent 抽屉与调整卡](截图/08-Agent抽屉与调整卡-深色.png) · [09 · 对话历史](截图/09-对话历史-深色.png) | 约 2/3 高的抽屉、示例卡片、接受与拒绝、快捷语句、草稿、分页与历史。 |
| [10 · Agent 窄屏](截图/10-Agent窄屏-深色.png) | 320px 下有独立消息滚动区，输入和快捷入口可达。 |
| [11 · 重复父任务进度](截图/11-重复父任务进度-局部.png) | 由重复桌面脚本截取的局部，固定测试日期。父任务尚未确认，子项全部完成，父进度为自定义权重合计 70%。 |

桌面自绘标题栏、旧称「子任务」以及开发版「调试上下文」反映的是截图拍摄时的原型。Android 使用「步骤」，布局和发布配置见[视觉规范](../02-界面与交互/02-视觉规范.md)和[开发路线](../04-实施与验收/01-开发路线.md)。

原型提示词中的多级子任务为历史口径。Android 的新增规则以[产品需求 R04](../01-产品与规则/01-产品需求.md#需求索引)和[步骤专项规则](../01-产品与规则/03-重复轮次、步骤、进度与跨天任务.md)中的一级步骤为准。

## 已有 Agent 证据

桌面原仓库此前在不同提交上验证过建任务、自然确认、重复轮次补勾、整卡改期和未来候选。部分后续复验遇到额度不足、超时或工具 JSON 不全。12 月 2 日的普通进度与完成协议已有模拟覆盖，真实模型待复验。当前 Android 交接保留[原型系统提示词](原型系统提示词.txt)用于核对原来对话方式，端上工具和字段应以[Agent 设计](../03-技术设计/02-Agent设计.md)为依据。

## 原仓库溯源

下列路径以桌面仓库根目录为起点，仅用于追查原型细节。交接包可以独立带走。

| 要追查的内容 | 原文件或目录 |
| --- | --- |
| 产品范围、原规则与验收 | `docs/产品需求.md`、`docs/重复任务.md`、`docs/开发计划.md`、`docs/待确认需求.md` |
| 页面与操作 | `docs/竖屏重构/README.md`、`docs/竖屏重构/交互说明.md`、`docs/竖屏重构/界面设计.md`、`docs/设计规范.md` |
| Agent 场景、历史结论与提示词 | `docs/Agent场景用例.md`、`docs/Agent验证记录.md`、`docs/Agent提示词调研.md`、`docs/agent-flow.html`、`src/agent/prompt.ts` |
| 两视图、任务树展示、对话和主题代码 | `src/renderer/App.vue`、`src/renderer/components/`、`src/renderer/lib/taskGroups.ts`、`src/renderer/style.css`、`src/renderer/portrait.css` |
| 业务状态、命令和日期结算 | `src/domain/model.ts`、`src/domain/operations.ts`、`src/domain/recurrence.ts`、`src/domain/progress.ts`、`src/domain/conversations.ts` |
| 数据写入、Agent 运行和宿主 | `src/persistence/storage.ts`、`src/agent/`、`src/desktop/main.ts`、`src/desktop/preload.ts`、`docs/技术方案.md` |
| 验证入口 | `tests/README.md`、`tests/portrait.desktop.mjs`、`tests/today.desktop.mjs`、`tests/task-fields.desktop.mjs`、`tests/recurrence.desktop.mjs` |

原文局部有历史口径。重要性按现在界面和 schema 的四档加未设置，Agent `patch` 按当前动作 schema 的字段，日期显示以本次构建实际表现和 R09、A27 为准。
