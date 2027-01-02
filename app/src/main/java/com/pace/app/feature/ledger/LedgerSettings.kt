package com.pace.app.feature.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.format.DateTimeFormatter
import java.time.OffsetDateTime
import kotlinx.coroutines.launch

@Composable
internal fun LedgerSettings(
    model: LedgerViewModel, book: Ledger, scroll: ScrollState, configured: Boolean,
    themeSelector: @Composable () -> Unit, onModelSettings: () -> Unit, catalog: () -> Unit,
) {
    var balance by rememberSaveable { mutableStateOf(false) }
    var privacy by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Fit("设置", 24, weight = FontWeight.Bold)
        SettingsGroup("主题") {
            themeSelector()
            HorizontalDivider(Modifier.padding(top = 8.dp))
            Row(Modifier.fillMaxWidth().clickable(onClick = onModelSettings).padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Heading("模型设置")
                    Hint("服务地址、模型和 API Key")
                }
                Hint(if (configured) "已配置" else "未配置")
                Icon(Icons.Default.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
            }
        }
        Hint("主题和模型服务的更改会应用到整个 PACE。")
        SettingsGroup("记账") {
            Setting("分类与标签", "分类", catalog)
            HorizontalDivider()
            Setting("总余额", "余额", { balance = true }, book.balance()?.let { "¥${it.money()}" } ?: "未设置")
            HorizontalDivider()
            Setting("数据与隐私", "隐私", { privacy = true })
        }
    }
    if (balance) {
        var input by rememberSaveable { mutableStateOf("") }
        LedgerSheet("总余额", { balance = false }) {
            Hint("当前余额")
            Fit(book.balance()?.let { "¥ ${it.money()}" } ?: "未设置", 32, weight = FontWeight.Bold)
            book.calibration?.let {
                val instant = OffsetDateTime.parse(it.happened).format(DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm"))
                Hint("上次校正于 $instant   ¥${it.amount.money()}")
            }
            HorizontalDivider()
            Heading("校正余额")
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                prefix = { Text("¥ ") }, placeholder = { Text("输入现在的总余额") })
            Hint("只计算发生在校正之后的收支，校正不会新增流水。")
            val amount = cents(input.trim(), balance = true)
            Button({ model.correct(requireNotNull(amount)) { balance = false } }, Modifier.fillMaxWidth(),
                enabled = amount != null && !model.busy) { Text("保存") }
        }
    }
    if (privacy) LedgerSheet("数据与隐私", { privacy = false }) {
        SelectionContainer {
            Text("""账目、分类、标签、图标、余额及记账对话保存在本机，独立于任务和日记。卸载或清除数据会丢失账本。隐境只隐藏入口，不提供身份验证或账本加密。

主动发送对话时，配置的模型服务会收到当前时间、输入、当前会话最近几轮和按需查询的账目信息。模型可按你的要求直接改账，操作后可撤销。不会发送任务或日记内容。

使用 AI 绘图时，绘图请求仅包含分类名称和绘制说明。连接测试使用固定样例。手动记账和统计无需联网。""")
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, MaterialTheme.shapes.large)
        .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.large).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(title)
        content()
    }
}

@Composable
private fun Setting(title: String, icon: String, open: () -> Unit, summary: String = "") {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = open),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(icon, MaterialTheme.colorScheme.primary, Modifier.size(21.dp))
        Text(title, Modifier.weight(1f))
        if (summary.isNotEmpty()) Fit(summary, 14, Modifier.widthIn(max = 128.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(Icons.Default.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun Catalog(
    model: LedgerViewModel, book: Ledger, scroll: ScrollState, fromEditor: Boolean, back: () -> Unit,
) {
    var editing by remember { mutableStateOf<Label?>(null) }
    val categories = book.labels.values.filter { it.kind != Kind.Tag }
    val (builtIn, custom) = categories.partition { it.id.startsWith("builtin-") }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, if (fromEditor) "返回记账" else "返回设置") }
            Heading("分类与标签")
        }
        Heading("默认分类")
        LabelGrid(builtIn) { editing = it }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading("自定义分类", Modifier.weight(1f))
            TextButton({ editing = Label(name = "", kind = Kind.Expense) }) { Text("新增分类") }
        }
        custom.forEach { label ->
            Row(Modifier.fillMaxWidth().clickable { editing = label }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Badge(label)
                Text(label.name, Modifier.weight(1f))
                Hint(if (strokes(label.icon) != null) "AI 绘制" else label.kind.title)
                Icon(Icons.Default.KeyboardArrowRight, null)
            }
        }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading("标签", Modifier.weight(1f))
            TextButton({ editing = Label(name = "", kind = Kind.Tag) }) { Text("新增标签") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            book.names(Kind.Tag).forEach { tag ->
                AssistChip(onClick = { editing = tag }, label = { Text(tag.name) })
            }
        }
    }
    editing?.let { LabelSheet(model, book, it) { editing = null } }
}

@Composable
private fun LabelSheet(model: LedgerViewModel, book: Ledger, target: Label, close: () -> Unit) {
    val base = remember { book }
    val tag = target.kind == Kind.Tag
    val type = if (tag) "标签" else "分类"
    val existing = target.id in base.labels
    var draft by remember { mutableStateOf(target) }
    var chooseIcon by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var transfer by remember { mutableStateOf<String?>(null) }
    var drawing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val settings by model.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val canDraw = !tag && !existing && draft.icon.isEmpty() && settings.hasKey && !failed
    val busy = drawing || model.busy
    fun save(label: Label) {
        model.edit(base, close) { this.save(label.copy(name = label.name.trim())) }
    }
    fun draw(andSave: Boolean) {
        drawing = true
        val current = draft
        scope.launch {
            val generated = model.draw(current.name.trim())
            drawing = false
            failed = generated == null
            draft = current.copy(icon = generated ?: current.icon)
            if (andSave) save(draft)
        }
    }
    LedgerSheet((if (existing) "编辑" else "新增") + type, close) {
        if (!tag) {
            Box(Modifier.align(Alignment.CenterHorizontally)) { Badge(draft, 76) }
            if (!existing) {
                Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(Kind.Expense, Kind.Income).forEach { kind ->
                        FilterChip(draft.kind == kind, { draft = draft.copy(kind = kind) }, enabled = !busy,
                            label = { Text(kind.title) })
                    }
                }
            }
        }
        OutlinedTextField(draft.name, { draft = draft.copy(name = it.take(30)) }, Modifier.fillMaxWidth(),
            label = { Text("${type}名称") }, singleLine = true, enabled = !busy)
        if (!tag) {
            Row(Modifier.fillMaxWidth().widthIn(max = 360.dp).align(Alignment.CenterHorizontally),
                horizontalArrangement = Arrangement.SpaceEvenly) {
                palette.forEachIndexed { index, color ->
                    Box(Modifier.weight(1f).padding(3.dp).aspectRatio(1f).clip(CircleShape).background(color)
                        .semantics { contentDescription = listOf("薄荷绿","天蓝","淡紫","粉色","橙色","黄色","浅绿","红色")[index] }
                        .clickable(enabled = !busy) { draft = draft.copy(color = index) }, contentAlignment = Alignment.Center) {
                        if (draft.color == index) Icon(Icons.Default.Check, "已选中", tint = Color(0xff17352c))
                    }
                }
            }
            if (failed) Hint("绘制失败，已保留当前图标。")
            if (drawing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (settings.hasKey) OutlinedButton({ draw(false) }, Modifier.fillMaxWidth(),
                enabled = draft.name.isNotBlank() && !busy) { Text("让 AI 重新绘制") }
            else Hint("未配置模型，使用已有或通用图标。")
            TextButton({ chooseIcon = true }, Modifier.align(Alignment.CenterHorizontally), enabled = !busy) {
                Text("选择已有图标")
            }
            if (canDraw) Hint("绘制时只发送分类名，失败时先用通用图标。")
        }
        Button({ if (canDraw) draw(true) else save(draft) }, Modifier.fillMaxWidth(),
            enabled = draft.name.isNotBlank() && !busy) { Text(if (canDraw) "保存并让 AI 绘制" else "保存") }
        if (canDraw) TextButton({ save(draft) }, Modifier.align(Alignment.CenterHorizontally), enabled = !busy) {
            Text("仅本机保存")
        }
        if (existing) TextButton({ deleting = true }, Modifier.align(Alignment.CenterHorizontally), enabled = !busy) {
            Text("删除$type", color = MaterialTheme.colorScheme.error)
        }
    }
    if (chooseIcon) LedgerSheet("选择已有图标", { chooseIcon = false }) {
        LabelGrid((defaults + base.labels.values.filter { it.kind != Kind.Tag && it.icon.isNotEmpty() }).distinctBy { it.icon }) {
            draft = draft.copy(icon = it.icon)
            chooseIcon = false
        }
    }
    if (deleting) {
        val needsTransfer = base.items.values.any { it.category == target.id }
        if (needsTransfer && transfer == null) LedgerSheet("将原有流水转入", { deleting = false }) {
            val choices = base.names(target.kind).filter { it.id != target.id }
            if (choices.isEmpty()) Hint("请先新建一个同方向分类")
            LabelGrid(choices) { transfer = it.id }
        } else {
            val destination = transfer?.let { "，原流水转入「${base.labels.getValue(it).name}」" }.orEmpty()
            ConfirmDelete("删除$type「${target.name}」$destination？", { deleting = false; transfer = null }) {
                deleting = false
                model.edit(base, close) { remove(target.id, transfer) }
            }
        }
    }
}
