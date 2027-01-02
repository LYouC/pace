package com.pace.app.feature.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pace.app.R
import java.time.OffsetDateTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LedgerChat(
    model: LedgerViewModel, configured: Boolean, settings: () -> Unit, manual: () -> Unit, close: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var history by remember { mutableStateOf(false) }
    val turns = model.turns.filter { it.session == model.session }
    val pending = model.pending
    val ready = pending == null && !model.busy
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceContainerLow, dragHandle = null) {
        val density = LocalDensity.current
        val keyboard = WindowInsets.ime.getBottom(density) > 0
        BoxWithConstraints {
            val inset = WindowInsets.safeDrawing.getTop(density)
            val height = (maxHeight - with(density) { inset.toDp() }).coerceAtLeast(0.dp)
            Column(Modifier.height(height).fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_agent), null, Modifier.size(23.dp), tint = colors.primary)
                    Fit("记账对话", 18, Modifier.weight(1f).padding(start = 6.dp))
                    IconButton({ history = true }, enabled = ready) {
                        Glyph("历史", colors.onSurfaceVariant, Modifier.size(23.dp).semantics { contentDescription = "历史对话" })
                    }
                    IconButton({ model.select(newId()) }, enabled = ready) { Icon(Icons.Default.Edit, "新建对话") }
                    IconButton(close) { Icon(Icons.Default.KeyboardArrowDown, "收起对话") }
                }
                HorizontalDivider()
                key(model.session) {
                    val list = rememberLazyListState()
                    val count = turns.size + if (pending != null || model.chatError != null) 1 else 0
                    LaunchedEffect(count, keyboard, height, model.chatError) {
                        if (count > 0) list.scrollToItem(count - 1)
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (count == 0) item {
                            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Heading("今天有什么收支？")
                                Hint("比如「昨天打车 36，今天午饭 28」")
                                Hint("明确的改动会直接保存，可整组撤销。")
                                if (!configured) TextButton(settings) { Text("配置模型服务") }
                            }
                        }
                        itemsIndexed(turns, key = { _, turn -> turn.id }) { index, turn ->
                            val date = OffsetDateTime.parse(turn.sent).toLocalDate()
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (index == 0 || date != OffsetDateTime.parse(turns[index - 1].sent).toLocalDate()) {
                                    Hint(date.shortDay, Modifier.align(Alignment.CenterHorizontally))
                                }
                                Question(turn.question)
                                Row(verticalAlignment = Alignment.Top) {
                                    Icon(painterResource(R.drawable.ic_agent), null, Modifier.size(21.dp), tint = colors.primary)
                                    SelectionContainer(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                        Text(turn.answer, style = MaterialTheme.typography.bodyLarge)
                                    }
                                    if (turn.undone) Hint("已撤销")
                                    else if (turn.undo != null) TextButton({ model.undo(turn.id) }, enabled = ready,
                                        contentPadding = PaddingValues(horizontal = 6.dp)) { Text("撤销") }
                                }
                            }
                        }
                        if (pending != null) item {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Question(pending)
                                LinearProgressIndicator(Modifier.width(90.dp))
                                Hint("正在处理…")
                            }
                        } else model.chatError?.let { error ->
                            item {
                                Column {
                                    Text(error, color = colors.error)
                                    FlowRow {
                                        TextButton(model::send) { Text("重试") }
                                        TextButton(manual) { Text("手动记账") }
                                        TextButton(settings) { Text("模型设置") }
                                    }
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(if (pending == null) model.draft else "", { model.draft = it },
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(22.dp), maxLines = 4, enabled = pending == null,
                    placeholder = { Text("记一笔，或问 AI") }, trailingIcon = {
                        FilledIconButton(model::send, Modifier.padding(end = 6.dp), enabled = ready && model.draft.isNotBlank()) {
                            Icon(Icons.Default.KeyboardArrowUp, "发送")
                        }
                    })
            }
        }
    }
    if (history) LedgerSheet("历史对话", { history = false }) {
        if (model.turns.isEmpty()) Hint("还没有对话")
        model.turns.groupBy { it.session }.values.sortedByDescending { it.last().id }.forEach { rows ->
            Column(Modifier.fillMaxWidth().clickable { model.select(rows.first().session); history = false }
                .padding(vertical = 8.dp)) {
                Text(rows.first().question, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Hint("${OffsetDateTime.parse(rows.last().sent).toLocalDate()} · ${rows.size} 轮")
            }
        }
    }
}

@Composable
private fun ColumnScope.Question(text: String) {
    SelectionContainer(Modifier.align(Alignment.End).padding(start = 36.dp)
        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
        .padding(horizontal = 15.dp, vertical = 11.dp)) { Text(text) }
}
