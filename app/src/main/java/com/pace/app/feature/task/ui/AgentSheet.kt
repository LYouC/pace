package com.pace.app.feature.task.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pace.app.BuildConfig
import com.pace.app.R
import com.pace.app.core.designsystem.ChoiceMenu
import com.pace.app.core.designsystem.SectionHeading
import com.pace.app.core.designsystem.controlShape
import com.pace.app.core.designsystem.panelShape
import com.pace.app.core.model.ReplyActivity
import com.pace.app.core.model.ReplyPreview
import com.pace.app.feature.task.agent.AgentCoordinator
import com.pace.app.feature.task.agent.CardStatus
import com.pace.app.feature.task.agent.MessageRole
import com.pace.app.feature.task.agent.ProposalVersion
import com.pace.app.feature.task.agent.RequestState
import com.pace.app.feature.task.agent.RunningTurn
import com.pace.app.feature.task.data.CardRow
import com.pace.app.feature.task.data.SessionRow
import com.pace.app.feature.task.domain.TaskError
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val starters = listOf("帮我开始", "有点卡住", "拆分任务", "重新分析")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSheet(
    agent: AgentCoordinator,
    zone: ZoneId,
    onClose: () -> Unit,
    onModelSettings: () -> Unit,
) {
    val sessions by agent.sessions.collectAsStateWithLifecycle()
    val activeId by agent.activeSessionId.collectAsStateWithLifecycle()
    val view by agent.conversation.collectAsStateWithLifecycle()
    val running by agent.running.collectAsStateWithLifecycle()
    val error by agent.error.collectAsStateWithLifecycle()
    val model by agent.modelConfiguration.collectAsStateWithLifecycle()
    val active = sessions.firstOrNull { it.id == activeId }
    var history by rememberSaveable { mutableStateOf(false) }
    var contextSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        scrimColor = Color.Black.copy(alpha = 0.42f),
        dragHandle = null,
    ) {
        val density = LocalDensity.current
        val keyboardOpen = WindowInsets.ime.getBottom(density) > 0
        BoxWithConstraints {
            val topInset = WindowInsets.safeDrawing.getTop(density)
            val height = (maxHeight - with(density) { topInset.toDp() }).coerceAtLeast(0.dp)
            val inlineComposer = keyboardOpen || height < 250.dp
            val bubbleWidth = maxWidth * 0.84f
            Column(
                modifier = Modifier.fillMaxWidth().height(height).padding(bottom = 8.dp),
            ) {
                AgentHeader(onModelSettings, { history = true }, { agent.newSession() }, onClose)
                HorizontalDivider()
                if (active == null) {
                    Text("正在打开对话", Modifier.padding(14.dp))
                } else key(active.id) {
                    val messages = view?.takeIf { it.sessionId == active.id }?.messages.orEmpty()
                    val cards = view?.takeIf { it.sessionId == active.id }?.cards.orEmpty().groupBy(CardRow::messageId)
                    val activeTurn = running?.takeIf { it.sessionId == active.id }
                    var lastDisplayedTurn by remember { mutableStateOf<RunningTurn?>(null) }
                    val preview = activeTurn ?: lastDisplayedTurn
                    val request = preview?.requestId?.let { id -> messages.lastOrNull { it.id == id } }
                    val awaitingRoom = preview?.requestId != null &&
                        (request == null || request.state == RequestState.Running.name)
                    val turn = when {
                        request?.state == RequestState.Completed.name -> null
                        activeTurn != null -> activeTurn
                        awaitingRoom && error == null -> preview
                        else -> null
                    }
                    SideEffect { lastDisplayedTurn = turn }
                    val otherTurn = running?.takeIf { it.sessionId != active.id }
                    val list = rememberLazyListState()
                    val onDraft: (String) -> Unit = { agent.saveDraft(active.id, it) }
                    val onOptimize: () -> Unit = { agent.send("", optimize = true) }
                    val onContext: () -> Unit = { contextSessionId = active.id }
                    val messageCount = messages.size + listOfNotNull(turn, error).size
                    var lastScrollCount by rememberSaveable { mutableIntStateOf(-1) }
                    var lastScrollError by rememberSaveable { mutableStateOf<String?>(null) }
                    LaunchedEffect(messageCount, error) {
                        if (messageCount > 0 && (messageCount != lastScrollCount || error != lastScrollError)) {
                            list.scrollToItem(messageCount - 1)
                        }
                        lastScrollCount = messageCount
                        lastScrollError = error
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        state = list,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (messageCount == 0) {
                            item {
                                Column(
                                    Modifier.fillMaxWidth().padding(vertical = if (inlineComposer) 8.dp else 32.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    if (!inlineComposer) {
                                        Icon(
                                            painterResource(R.drawable.ic_agent), null,
                                            Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                                                .padding(14.dp).size(28.dp),
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                    }
                                    Text("从一件想做的事开始", style = MaterialTheme.typography.titleMedium,
                                        textAlign = TextAlign.Center)
                                    if (!model.hasKey) {
                                        if (agent.allowFake) {
                                            Text("本地模拟对话", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                style = MaterialTheme.typography.bodySmall)
                                        } else {
                                            TextButton(onClick = onModelSettings) { Text("配置模型服务") }
                                        }
                                    }
                                }
                            }
                        }
                        items(messages, key = { it.id }) { message ->
                            val fromUser = message.role == MessageRole.User.name
                            val failed = message.state in setOf(RequestState.Failed.name, RequestState.Cancelled.name)
                            Box(Modifier.animateItem().fillMaxWidth(), contentAlignment = if (fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                                val bubble = if (fromUser) Modifier.widthIn(max = bubbleWidth)
                                    .background(MaterialTheme.colorScheme.primaryContainer,
                                        RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp) else Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                Column(bubble, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (fromUser) {
                                        SelectionContainer {
                                            Text(
                                                message.text, Modifier.semantics { contentDescription = "你" },
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                        }
                                    } else {
                                        AssistantMarkdown(message.text)
                                    }
                                    if (failed) {
                                        SelectionContainer {
                                            Text(message.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                                        }
                                        if (message == messages.last() && running == null) {
                                            TextButton(onClick = { agent.retry(message) }) { Text("重试") }
                                        }
                                    }
                                }
                            }
                            cards[message.id].orEmpty().groupBy { it.groupId ?: it.id }.values.forEach { group ->
                                val first = group.first()
                                val groupId = first.groupId
                                val version = first.groupRevision
                                AdjustmentCards(group) { accept ->
                                    if (groupId != null && version != null) agent.decideGroup(ProposalVersion(groupId, version), accept)
                                }
                            }
                        }
                        if (turn != null) {
                            item(key = "agent-running-${turn.id}") {
                                LiveAgentReply(turn.reply)
                            }
                        }
                        if (error != null) {
                            item(key = "agent-error") {
                                SelectionContainer {
                                    Text(
                                        error.orEmpty(),
                                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    if (!inlineComposer) AgentShortcuts(running != null, onDraft, onOptimize)
                    ChatComposer(
                        active.draft, busy = running != null, canCancel = activeTurn != null, onDraft = onDraft,
                        onSend = { agent.send(it) }, onCancel = agent::cancel,
                        onReturnToTurn = otherTurn?.let { { agent.select(it.sessionId) } },
                        onContext = onContext, inline = inlineComposer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = if (inlineComposer) 6.dp else 0.dp),
                    )
                }
            }
        }
    }

    if (history) {
        ChatHistory(sessions, activeId, running?.sessionId, zone, onDismiss = { history = false }, onSelect = {
            agent.select(it)
            history = false
        }, onDelete = agent::deleteSession)
    }
    active?.takeIf { it.id == contextSessionId }?.let { session ->
        var chunks by remember(session.id, session.draft) { mutableStateOf<List<String>?>(null) }
        LaunchedEffect(session.id, session.draft) {
            chunks = agent.previewContext(session.id, session.draft) ?: listOf("暂时无法读取上下文")
        }
        val sentRequest = if (BuildConfig.DEBUG) {
            val request by agent.modelRequestPreview.collectAsStateWithLifecycle()
            request?.takeIf { it.sessionId == session.id }
        } else null
        var showRequest by remember(session.id) { mutableStateOf(false) }
        val request = sentRequest?.takeIf { showRequest }
        AlertDialog(
            onDismissRequest = { contextSessionId = null },
            title = { Text(if (request == null) "当前上下文" else "最近一次实发请求") },
            text = {
                key(request != null) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                        if (request == null) {
                            item {
                                Text(
                                    "发送时会读取最新数据。模型可按需查询任务详情和本会话更早的消息。",
                                    Modifier.padding(bottom = 8.dp),
                                )
                            }
                        }
                        items(request?.chunks ?: chunks ?: listOf("正在读取上下文")) { chunk ->
                            SelectionContainer {
                                Text(chunk.removeSuffix("\n"))
                            }
                        }
                    }
                }
            },
            dismissButton = if (sentRequest == null) null else {
                {
                    TextButton(onClick = { showRequest = !showRequest }) {
                        Text(if (request == null) "查看实发请求" else "返回上下文")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { contextSessionId = null }) { Text("关闭") } },
        )
    }
}

@Composable
private fun LiveAgentReply(reply: ReplyPreview) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val hasReasoning = reply.reasoning.isNotBlank()
    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180))
    val status = when (val activity = reply.activity) {
        ReplyActivity.Waiting -> "正在等待回复"
        ReplyActivity.Thinking -> "正在思考"
        ReplyActivity.UsingTools -> "正在处理工具请求"
        ReplyActivity.Processing -> "正在处理改动"
        is ReplyActivity.Retrying -> "正在重试（${activity.attempt}/3）"
        is ReplyActivity.Writing -> null
    }
    val label = when {
        !hasReasoning -> status
        status == null || reply.activity == ReplyActivity.Thinking -> "思考"
        else -> "思考 · $status"
    }
    val tone = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) {
            val action = if (hasReasoning) {
                Modifier.clickable(role = Role.Button) { expanded = !expanded }.semantics {
                    stateDescription = if (expanded) "已展开" else "已折叠"
                }
            } else Modifier
            Row(
                action.fillMaxWidth().heightIn(min = if (hasReasoning) 48.dp else 28.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (status != null) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp).clearAndSetSemantics {},
                        color = tone,
                        strokeWidth = 2.dp,
                    )
                }
                Text(
                    label,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    color = tone,
                    style = MaterialTheme.typography.labelLarge,
                )
                if (hasReasoning) {
                    Icon(
                        Icons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.rotate(angle),
                        tint = tone,
                    )
                }
            }
        }
        AnimatedVisibility(hasReasoning && expanded) {
            val bringIntoView = remember { BringIntoViewRequester() }
            LaunchedEffect(bringIntoView) { bringIntoView.bringIntoView() }
            Surface(
                Modifier.fillMaxWidth().bringIntoViewRequester(bringIntoView),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                SelectionContainer(
                    Modifier.heightIn(max = 144.dp).verticalScroll(rememberScrollState()).padding(10.dp),
                ) {
                    Text(reply.reasoning, color = tone, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        val writing = reply.activity as? ReplyActivity.Writing
        if (writing != null) {
            AssistantMarkdown(writing.text, streaming = true)
        }
    }
}

@Composable
private fun AgentHeader(onModelSettings: () -> Unit, onHistory: () -> Unit, onNewSession: () -> Unit, onClose: () -> Unit) {
    val tint = MaterialTheme.colorScheme.onPrimaryContainer
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val compact = maxWidth < 90.dp * LocalDensity.current.fontScale
            Text(
                if (compact) "对话" else "Agent 对话",
                Modifier.semantics { heading() }, color = tint, style = MaterialTheme.typography.titleMedium,
            )
        }
        IconButton(onClick = onModelSettings) { Icon(Icons.Outlined.Settings, "模型设置", Modifier.size(20.dp)) }
        IconButton(onClick = onHistory) {
            Icon(painterResource(R.drawable.ic_history), "对话历史", Modifier.size(20.dp))
        }
        IconButton(onClick = onNewSession) { Icon(Icons.Outlined.Add, "新建对话", Modifier.size(20.dp)) }
        IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "关闭 Agent 对话", Modifier.size(20.dp)) }
    }
}

@Composable
private fun ChatComposer(
    draft: String,
    busy: Boolean,
    canCancel: Boolean,
    onDraft: (String) -> Unit,
    onSend: (String) -> Unit,
    onCancel: () -> Unit,
    onReturnToTurn: (() -> Unit)?,
    onContext: () -> Unit,
    inline: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val outline by animateColorAsState(if (focused) colors.primary else colors.outlineVariant, tween(170))
    val container = modifier.fillMaxWidth().background(colors.surface, panelShape).border(1.dp, outline, panelShape)
        .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
    val action: @Composable () -> Unit = {
        when {
            canCancel -> FilledIconButton(onClick = onCancel, shape = CircleShape) {
                Icon(Icons.Outlined.Close, "取消生成")
            }
            onReturnToTurn != null -> IconButton(onClick = onReturnToTurn) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回生成中的对话")
            }
            else -> FilledIconButton(onClick = { onSend(draft) }, enabled = !busy && draft.isNotBlank(),
                shape = CircleShape) { Icon(Icons.AutoMirrored.Outlined.Send, "发送") }
        }
    }
    Box(container) {
        DetailTextInput(
            "说说你想做的事", draft, onDraft,
            modifier = Modifier.onFocusChanged { focused = it.hasFocus }
                .then(if (inline) Modifier.padding(end = 50.dp) else Modifier.padding(bottom = 48.dp)),
            singleLine = false, maxLines = 4,
        )
        Row(
            Modifier.align(Alignment.BottomEnd).then(if (inline) Modifier else Modifier.fillMaxWidth()),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!inline) {
                TextButton(onClick = onContext, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("查看当前上下文", style = MaterialTheme.typography.labelMedium)
                }
            }
            action()
        }
    }
}

@Composable
private fun AgentShortcuts(busy: Boolean, onDraft: (String) -> Unit, onOptimize: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val colors = MaterialTheme.colorScheme
        val padding = PaddingValues(horizontal = 12.dp)
        starters.forEach { starter ->
            OutlinedButton(
                onClick = { onDraft(starter) }, contentPadding = padding,
                border = BorderStroke(1.dp, colors.outlineVariant),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.surface),
            ) { Text(starter, style = MaterialTheme.typography.labelMedium) }
        }
        Button(onClick = onOptimize, enabled = !busy, contentPadding = padding,
            colors = ButtonDefaults.buttonColors(containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer)) { Text("一键优化", style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
private fun AdjustmentCards(cards: List<CardRow>, onDecision: (Boolean) -> Unit) {
    val first = cards.first()
    val target = if (cards.size == 1) first.taskTitle else "这组变更"
    OutlinedCard(Modifier.fillMaxWidth().padding(top = 4.dp), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cards.forEach { card ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(card.taskTitle, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Text(card.scope, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (first.reason.isNotBlank()) {
                SelectionContainer {
                    Text(first.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val status = CardStatus.valueOf(first.status)
            val reason = TaskError.entries.firstOrNull { it.name == first.error }?.message()
            if (reason != null) {
                Text(reason, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
            if (status == CardStatus.Pending && first.groupId != null) {
                Row {
                    OutlinedButton(
                        onClick = { onDecision(true) },
                        shape = controlShape,
                        modifier = Modifier.semantics { contentDescription = "确认" + target + "的调整" },
                    ) { Text(if (cards.size == 1) "确认" else "确认这组变更", Modifier.clearAndSetSemantics { }) }
                    TextButton(
                        onClick = { onDecision(false) },
                        modifier = Modifier.semantics { contentDescription = "拒绝" + target + "的调整" },
                    ) { Text("拒绝", Modifier.clearAndSetSemantics { }) }
                }
            } else {
                Text(status.label, Modifier.clearAndSetSemantics {
                    contentDescription = target + "的调整" + status.label
                    liveRegion = LiveRegionMode.Polite
                })
            }
        }
    }
}

@Composable
private fun ChatHistory(
    sessions: List<SessionRow>,
    currentId: String?,
    runningId: String?,
    zone: ZoneId,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var pageSize by rememberSaveable { mutableIntStateOf(5) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    val pageCount = ((sessions.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    val currentPage = page.coerceAtMost(pageCount - 1)
    val timestamp = remember(zone) { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(zone) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val colors = MaterialTheme.colorScheme
        Surface(
            Modifier.padding(14.dp).widthIn(max = 420.dp).fillMaxWidth().heightIn(max = 480.dp),
            shape = panelShape, color = colors.surface,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SectionHeading("对话历史", Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "关闭对话历史") }
                }
                Text(
                    "按最近活动排序，最多保留 1000 个对话。",
                    Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(sessions.drop(currentPage * pageSize).take(pageSize), key = { it.id }) { session ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val status = when (session.id) {
                                runningId -> "正在生成 · "
                                currentId -> "当前 · "
                                else -> ""
                            }
                            OutlinedCard(onClick = { onSelect(session.id) }, modifier = Modifier.weight(1f),
                                shape = controlShape,
                                border = BorderStroke(1.dp, if (session.id == currentId) colors.outline else colors.outlineVariant),
                            ) {
                                Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.Center) {
                                    Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium)
                                    Text(status + timestamp.format(Instant.ofEpochMilli(session.updatedAt)),
                                        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                }
                            }
                            IconButton(onClick = { target = session.id }, enabled = session.id != runningId) {
                                Icon(Icons.Outlined.Delete, "删除对话 ${session.title}")
                            }
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    ChoiceMenu(pageSize, listOf(5, 10, 20), { "每页 $it 条" }) {
                        pageSize = it
                        page = 0
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = currentPage > 0, onClick = { page = currentPage - 1 }) { Text("上一页") }
                        Text("${currentPage + 1} / $pageCount 页", style = MaterialTheme.typography.labelSmall)
                        TextButton(enabled = currentPage + 1 < pageCount, onClick = { page = currentPage + 1 }) { Text("下一页") }
                    }
                }
            }
        }
    }
    if (target != null) {
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text("删除对话") },
            text = { Text("将删除这段对话的消息、草稿和调整卡。") },
            confirmButton = {
                TextButton(onClick = {
                    target?.let(onDelete)
                    target = null
                }, enabled = target != runningId) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { target = null }) { Text("取消") } },
        )
    }
}
