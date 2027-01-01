package com.pace.app.shell.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pace.app.core.designsystem.SectionHeading
import com.pace.app.core.designsystem.controlShape
import com.pace.app.core.designsystem.panelShape
import com.pace.app.core.model.ModelSettingsStore

@Composable
internal fun ModelSettingsPage(store: ModelSettingsStore, onBack: () -> Unit) {
    val settings by store.settings.collectAsStateWithLifecycle()
    val writer = viewModel { ModelSettingsViewModel(store) }
    val write by writer.write.collectAsStateWithLifecycle()
    val connectionTest by writer.connectionTest.collectAsStateWithLifecycle()
    val saving = write != ModelSettingsWrite.Idle
    val testing = connectionTest == ModelConnectionTest.Running
    val busy = saving || testing
    val close = {
        writer.resetTest()
        onBack()
    }
    var address by rememberSaveable { mutableStateOf(settings.address) }
    var model by rememberSaveable { mutableStateOf(settings.model) }
    var reasoningEffort by rememberSaveable { mutableStateOf(settings.reasoningEffort.orEmpty()) }
    var key by remember { mutableStateOf("") }
    var feedback by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var showDataUsage by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = colors.background,
        unfocusedContainerColor = colors.background,
        unfocusedBorderColor = colors.outlineVariant,
        disabledContainerColor = colors.background,
    )
    LaunchedEffect(write) {
        val receipt = write as? ModelSettingsWrite.Receipt ?: return@LaunchedEffect
        val savedSettings = receipt.savedSettings
        failed = savedSettings == null
        feedback = receipt.message
        if (savedSettings != null) {
            address = savedSettings.address
            model = savedSettings.model
            reasoningEffort = savedSettings.reasoningEffort.orEmpty()
            key = ""
        }
        writer.acknowledge(receipt)
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(
        dismissOnBackPress = !saving, dismissOnClickOutside = !saving, usePlatformDefaultWidth = false,
    )) {
        Surface(
            Modifier.imePadding().padding(14.dp).widthIn(max = 440.dp).fillMaxWidth(),
            shape = panelShape, color = colors.surface,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SectionHeading("模型设置", Modifier.weight(1f))
                    IconButton(enabled = !saving, onClick = close) { Icon(Icons.Outlined.Close, "关闭模型设置") }
                }
                SelectionContainer {
                    Text("发送对话时，pace 会向所选服务共享消息和相关工作区数据。",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = address, onValueChange = {
                        address = it
                        writer.resetTest()
                    }, label = { Text("HTTPS 服务地址") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    enabled = !busy,
                    shape = controlShape,
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = model, onValueChange = {
                        model = it
                        writer.resetTest()
                    }, label = { Text("模型名称") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    enabled = !busy,
                    shape = controlShape,
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = reasoningEffort, onValueChange = {
                        reasoningEffort = it
                        writer.resetTest()
                    },
                    label = { Text("思考强度（可选）") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    enabled = !busy,
                    shape = controlShape,
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    supportingText = { Text("留空使用服务默认值。") },
                )
                OutlinedTextField(
                    value = key, onValueChange = {
                        key = it
                        writer.resetTest()
                    }, label = { Text("API Key") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    enabled = !busy,
                    shape = controlShape,
                    colors = fieldColors,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    supportingText = {
                        if (settings.hasKey) Text("已配置。服务地址相同可以留空沿用。")
                    },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(shape = controlShape, enabled = !busy, onClick = {
                        focus.clearFocus()
                        writer.save(address, model, key, reasoningEffort)
                    }) { Text("保存模型设置") }
                    TextButton(enabled = !saving, onClick = {
                        focus.clearFocus()
                        if (testing) writer.resetTest() else writer.test(address, model, key, reasoningEffort)
                    }) { Text(if (testing) "取消测试" else "测试连接") }
                    TextButton(enabled = !saving, onClick = {
                        focus.clearFocus()
                        showDataUsage = true
                    }) { Text("数据与隐私", style = MaterialTheme.typography.labelMedium) }
                }
                ModelConnectionFeedback(connectionTest)
                if (settings.hasKey) TextButton(onClick = { confirmClear = true }, enabled = !busy) {
                    Text("清除模型设置")
                }
                feedback?.let {
                    Text(
                        it,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
    if (showDataUsage) DataUsageDialog { showDataUsage = false }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清除模型设置") },
            text = { Text("将清除本机保存的服务地址、模型名称、思考强度和 API Key。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    focus.clearFocus()
                    writer.clear()
                }) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun ModelConnectionFeedback(test: ModelConnectionTest) {
    val message = when (test) {
        ModelConnectionTest.Idle -> return
        ModelConnectionTest.Running -> "正在测试模型连接…"
        is ModelConnectionTest.Failure -> "测试失败 · ${test.message}"
        is ModelConnectionTest.Success -> {
            val result = test.result
            val locale = LocalLocale.current.platformLocale
            val elapsed = String.format(locale, "%.1f 秒", result.elapsedSeconds)
            val total = result.totalTokens?.let { String.format(locale, "%.1f token/s", it / result.elapsedSeconds) } ?: "未报告"
            val generated = result.outputTokens?.let { String.format(locale, "%.1f token/s", it / result.elapsedSeconds) } ?: "未报告"
            val tokens = result.reasoningTokens
            val reasoning = when {
                tokens != null && tokens > 0 -> "已使用（$tokens token）"
                result.hasReasoningContent -> "已返回思考内容"
                tokens == 0 -> "未使用"
                else -> "服务未报告"
            }
            "连接成功 · $elapsed\n总吞吐（输入和输出）$total\n生成速度 $generated\n思考 $reasoning"
        }
    }
    Text(
        message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall,
        color = if (test is ModelConnectionTest.Failure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
}
