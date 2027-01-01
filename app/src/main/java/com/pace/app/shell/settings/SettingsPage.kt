package com.pace.app.shell.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.pace.app.R
import com.pace.app.core.designsystem.ChoiceMenu
import com.pace.app.core.designsystem.DetailIcon
import com.pace.app.core.designsystem.DetailLine
import com.pace.app.core.designsystem.Landscape
import com.pace.app.core.designsystem.PageHeading
import com.pace.app.core.designsystem.SectionHeading
import com.pace.app.core.designsystem.controlShape
import com.pace.app.core.designsystem.isDark
import com.pace.app.core.designsystem.pagePadding
import com.pace.app.core.preferences.ThemeMode
import com.pace.app.feature.task.agent.AgentExecutionMode
import com.pace.app.feature.task.ui.CalendarReminderSettings
import com.pace.app.shell.entrance.HiddenSceneSetting
import com.pace.app.shell.update.AppUpdateSetting

@Composable
internal fun SettingsPage(
    theme: ThemeMode,
    preference: String,
    onThemeChange: (ThemeMode) -> Unit,
    onSavePreference: (String) -> Unit,
    agentExecutionMode: AgentExecutionMode,
    onAgentExecutionModeChange: (AgentExecutionMode) -> Unit,
    modifier: Modifier = Modifier,
    scroll: ScrollState,
    onModelSettings: () -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf(preference) }
    var saved by rememberSaveable { mutableStateOf(false) }
    var showDataUsage by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(pagePadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PageHeading("设置")
        OutlinedCard(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, colors.outlineVariant)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeading("工作台")
                Text("主题", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                ThemeSelector(theme, onThemeChange)
                HiddenSceneSetting(theme.isDark())
                CalendarReminderSettings()
                Text("明确偏好", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                OutlinedTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        saved = false
                    },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "明确偏好" },
                    placeholder = { Text("例如，上午适合专注，晚上留出休息时间。") },
                    minLines = 3, shape = controlShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.background,
                        unfocusedContainerColor = colors.background,
                        unfocusedBorderColor = colors.outlineVariant,
                    ),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Button(shape = controlShape, onClick = {
                        focus.clearFocus()
                        onSavePreference(draft)
                        saved = true
                    }) { Text("保存设置") }
                    AnimatedVisibility(saved) {
                        Text("已保存到本机", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
        OutlinedCard(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, colors.outlineVariant)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeading("Agent 执行方式")
                ChoiceMenu(
                    agentExecutionMode, AgentExecutionMode.entries, { it.label },
                    modifier = Modifier.fillMaxWidth(), accessibilityLabel = "Agent 执行方式", alignEnd = true,
                    onChange = onAgentExecutionModeChange,
                )
                Text(
                    when (agentExecutionMode) {
                        AgentExecutionMode.ConfirmEachTime -> "先查看调整卡，再决定是否应用。"
                        AgentExecutionMode.Direct -> "Agent 直接应用改动，并在对话里告知结果。"
                    },
                    modifier = Modifier.animateContentSize(tween(180)),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
            }
        }
        OutlinedCard(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, colors.outlineVariant)) {
            Column(Modifier.padding(14.dp)) {
                SectionHeading("模型服务")
                DetailLine(Modifier.clickable(onClick = onModelSettings, role = Role.Button),
                    icon = {
                        Icon(painterResource(R.drawable.ic_model_settings), null, Modifier.size(20.dp),
                            tint = colors.onPrimaryContainer)
                    }) {
                    Column(Modifier.weight(1f)) {
                        Text("模型设置", style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer)
                        Text("服务地址、模型与 API Key", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DetailIcon(Icons.AutoMirrored.Outlined.KeyboardArrowRight)
                }
            }
        }
        AppUpdateSetting()
        TextButton(onClick = {
            focus.clearFocus()
            showDataUsage = true
        }) { Text("数据与隐私") }
    }
    if (showDataUsage) DataUsageDialog { showDataUsage = false }
}

@Composable
private fun ThemeSelector(theme: ThemeMode, onThemeChange: (ThemeMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ThemeMode.entries.forEach { mode ->
            val selected = mode == theme
            val outline by animateColorAsState(if (selected) colors.primary else colors.outlineVariant, tween(180))
            Column(
                Modifier.weight(if (mode == ThemeMode.System) 1.45f else 1f)
                    .clip(controlShape).background(if (selected) colors.primaryContainer else colors.surface)
                    .border(if (selected) 2.dp else 1.dp, outline, controlShape)
                    .selectable(selected, role = Role.RadioButton) { onThemeChange(mode) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Landscape(Modifier.fillMaxWidth().height(38.dp), night = mode == ThemeMode.Dark,
                    split = mode == ThemeMode.System)
                Text(
                    when (mode) {
                        ThemeMode.System -> "跟随系统"
                        ThemeMode.Light -> "浅色"
                        ThemeMode.Dark -> "深色"
                    },
                    modifier = Modifier.padding(vertical = 6.dp), textAlign = TextAlign.Center,
                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
internal fun DataUsageDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 560.dp).fillMaxWidth(),
        title = { Text("数据与隐私") },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DataUsageSection(
                    "本机数据",
                    "任务、安排、完成记录、对话、草稿和偏好保存在此设备。手动管理任务可离线使用。",
                )
                DataUsageSection(
                    "日历提醒",
                    "选择日历后，pace 会读写自己的日程，任务标题、时间和重复规则可能随日历同步或共享。卸载或清除数据前，可在设置的「任务提醒」中停用日历提醒并确认原日程已移除。",
                )
                DataUsageSection(
                    "检查更新",
                    "点按检查更新或下载新版时，pace 会访问 GitHub，不会发送任务、对话或模型凭据。",
                )
                DataUsageSection(
                    "发给模型服务的内容",
                    "发送、使用「一键优化」或重试时，pace 会向你配置的 HTTPS 服务发送本轮消息和上下文。上下文可能包括任务说明、安排、同一会话的历史、明确偏好、能量状态和本地时间。模型还可以按需查询任务和本会话更早的消息，查询结果会发给同一服务。发送前可在对话里使用「查看当前上下文」。",
                )
                DataUsageSection(
                    "API Key",
                    "pace 用 Android 系统密钥加密 API Key，再保存到应用私有存储。发出模型请求时，API Key 用于向所配置的服务验证身份。",
                )
                DataUsageSection(
                    "删除数据",
                    "可在任务页删除任务，在对话历史删除会话，在模型设置清除模型配置和 API Key。也可在 Android 的 pace 应用信息中清除全部本机数据。服务端已接收内容的保存和删除方式由所配置服务的政策决定。",
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    )
}

@Composable
private fun DataUsageSection(title: String, body: String) {
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            Text(body)
        }
    }
}
