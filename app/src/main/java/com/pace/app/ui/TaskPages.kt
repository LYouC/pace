package com.pace.app.ui

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import com.pace.app.R
import com.pace.app.core.designsystem.controlShape
import com.pace.app.core.designsystem.focusOutline
import com.pace.app.core.designsystem.panelShape
import com.pace.app.data.Energy
import com.pace.app.displayLabel
import com.pace.app.domain.Arrangement as TaskArrangement
import com.pace.app.domain.DeleteTasksResult
import com.pace.app.domain.Importance
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.RepeatEvent
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.RepeatStatus
import com.pace.app.domain.Task
import com.pace.app.domain.TaskDeletionRequest
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskReference
import com.pace.app.domain.TaskTree
import com.pace.app.domain.TodayAction
import com.pace.app.domain.TodayGroup
import com.pace.app.domain.TodayPlan
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val spokenDateFormat = DateTimeFormatter.ofPattern("uuuu年M月d日")
private val compactDateFormat = DateTimeFormatter.ofPattern("uu-MM-dd")
private val monthDayFormat = DateTimeFormatter.ofPattern("M/d")
private val stepRowHeight = 36.dp
private val taskCardLineSpacing = 4.dp

@Stable
internal class TaskManagement {
    var active by mutableStateOf(false)
    var selected by mutableStateOf(emptyList<String>())
    var deleting by mutableStateOf(emptyList<TaskDeletionRequest>())
        private set
    var deletionErrors by mutableStateOf(emptyList<TaskError>())
        private set

    fun startDeletion(requests: List<TaskDeletionRequest>): Boolean {
        if (deleting.isNotEmpty() || requests.isEmpty()) return false
        deleting = requests
        return true
    }

    fun finishDeletion(result: DeleteTasksResult) {
        selected = selected - result.removedIds.toSet()
        deletionErrors = result.errors
        deleting = emptyList()
    }

    fun clearDeletionErrors() {
        deletionErrors = emptyList()
    }

    fun clear() {
        active = false
        selected = emptyList()
    }
}

@Composable
internal fun TodayPage(
    state: TodayUiState,
    energy: Energy?,
    onEnergyChange: (Energy?) -> Unit,
    onNew: (pending: Boolean) -> Unit,
    onOpen: (Task) -> Unit,
    onToggle: (Task, Boolean) -> Unit,
    onDelete: (List<TaskDeletionRequest>) -> Unit,
    onTodayAction: (Task, TodayAction) -> Unit,
    onMoveToToday: (Task) -> Unit,
    onProgress: (Task, Int) -> Unit,
    onRepeatAction: (Task, RepeatAction) -> Unit,
    onSkipSelected: (List<TaskReference>) -> Unit,
    management: TaskManagement,
    list: LazyListState,
    restoreTaskPath: List<String> = emptyList(),
    onFocusRestored: () -> Unit = {},
) {
    var repeatHistoryTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    val managing = management.active
    val plan = state.plan
    val tree = plan.tree
    val drag = remember(state.date) { TodayDrag() }
    val targets = remember(state.date) { TaskPressTargets() }
    val manageable = remember(plan) { plan.pendingGroups.map(TodayGroup::root).mapTo(hashSetOf(), Task::id) }
    val selectedIds = management.selected.filter { it in manageable }
    LaunchedEffect(manageable, state.loaded, state.loadFailed) {
        if (state.loaded && !state.loadFailed) management.selected = management.selected.filter { it in manageable }
    }
    BackHandler(enabled = managing, onBack = management::clear)
    val deletion = rememberTaskDeletion(state.tasks, management, onDelete)
    val returnFocus = remember { FocusRequester() }
    val returnView = remember { BringIntoViewRequester() }
    val returnModifier = Modifier.focusRequester(returnFocus).bringIntoViewRequester(returnView)
    val reminders = reminderSection(state, today = true)
    val pendingStart = 2 + reminders.itemCount + (if (plan.pendingGroups.isEmpty()) 1 else 0) + (if (managing) 1 else 0)
    var completedExpanded by rememberSaveable(state.date) { mutableStateOf(true) }
    val hasCompleted = plan.completedGroups.isNotEmpty()
    val visibleCompleted = if (completedExpanded) plan.completedGroups else emptyList()
    val completedStart = pendingStart + plan.pendingGroups.size + (if (hasCompleted) 1 else 0)
    val recentStart = completedStart + visibleCompleted.size + 1
    val returnTarget = if (state.loaded && restoreTaskPath.isNotEmpty()) {
        val groups = buildList {
            plan.pendingGroups.forEachIndexed { index, group ->
                add(group to TaskFocusTarget("group/${group.root.id}", pendingStart + index))
            }
            visibleCompleted.forEachIndexed { index, group ->
                add(group to TaskFocusTarget("group/${group.root.id}", completedStart + index))
            }
            plan.recentGroups.forEachIndexed { index, group ->
                add(group to TaskFocusTarget("group/${group.root.id}", recentStart + index))
            }
        }
        restoreTaskPath.firstNotNullOfOrNull { id ->
            groups.firstOrNull { (group, _) -> group.rows.any { it.id == id } }?.second?.copy(taskId = id)
        } ?: TaskFocusTarget("pending-heading", 1 + reminders.itemCount)
    } else null
    RestoreListFocus(list, returnTarget, returnFocus, returnView, onFocusRestored)
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().todayDragLayer(drag, list).taskPressLayer(targets, drag, onTodayAction),
        userScrollEnabled = drag.action == null,
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { TodayHeader(state.date, energy, onEnergyChange) }
        reminderItems(reminders, state, onOpen)
        item(key = "pending-heading") {
            TodayDropRegion(drag, "pending", TodayAction.Enqueue) {
                TaskSectionHeading(
                    "待推进", plan.pendingGroups.size,
                    modifier = (if (returnTarget?.key == "pending-heading") returnModifier else Modifier).focusable(),
                    management = management,
                    onNew = if (state.tasks.isNotEmpty() && !state.loadFailed) ({ onNew(true) }) else null,
                )
            }
        }
        if (plan.pendingGroups.isEmpty()) {
            item(key = "pending-empty") {
                when {
                    !state.loaded -> Text("正在读取任务")
                    state.loadFailed -> Text("无法读取本机任务", color = MaterialTheme.colorScheme.error)
                    state.tasks.isEmpty() -> EmptyPanel("给今天一个开始", action = "记下一件事", onAction = { onNew(false) },
                        hint = "建好任务后，在更多菜单中加入待推进。")
                    else -> TodayDropRegion(drag, "pending-empty", TodayAction.Enqueue) {
                        QuietRow("暂无待推进任务")
                    }
                }
            }
        }
        if (managing) {
            item {
                val ordinary = selectedIds.filterNot { it in state.repeating }
                val skipping = tree.independentSelections(selectedIds.filter { state.repeating[it]?.canAct == true }.toSet())
                TaskSelectionBar(selectedIds.size, manageable.size, onSelectAll = {
                    management.selected = if (selectedIds.size == manageable.size) emptyList() else manageable.toList()
                }, onDelete = { deletion.request(ordinary) }, canDelete = ordinary.isNotEmpty(),
                    onSkip = { onSkipSelected(skipping) }, canSkip = skipping.isNotEmpty(),
                )
            }
        }
        items(plan.pendingGroups, key = { "group/${it.root.id}" }) { group ->
            TodayDropRegion(drag, "pending/${group.root.id}", TodayAction.Enqueue, Modifier.animateItem()) { highlighted ->
                TodayTaskCard(
                    group, plan, tree, onOpen, onToggle, onTodayAction, onMoveToToday, onProgress,
                    state, onRepeatAction,
                    selected = if (managing) selectedIds else null,
                    targets = targets,
                    dropHighlighted = highlighted,
                    focusTaskId = returnTarget?.taskId,
                    modifier = returnModifier,
                    onSelect = { task, checked ->
                        management.selected = if (checked) selectedIds + task.id else selectedIds - task.id
                    },
                    onDelete = { deletion.request(listOf(it.id)) },
                    onShowHistory = { repeatHistoryTaskId = it.id },
                )
            }
        }
        if (hasCompleted) {
            item(key = "completed-heading") {
                val angle by animateFloatAsState(if (completedExpanded) 0f else -90f)
                TaskSectionHeading(
                    "今日已完成", plan.completedGroups.size,
                    modifier = Modifier.heightIn(min = 48.dp).clip(controlShape)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = if (completedExpanded) "折叠" else "展开",
                        ) { completedExpanded = !completedExpanded }
                        .semantics { stateDescription = if (completedExpanded) "已展开" else "已折叠" },
                    trailing = {
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.padding(end = 12.dp).rotate(angle),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                )
            }
        }
        items(visibleCompleted, key = { "group/${it.root.id}" }) { group ->
            TodayTaskCard(
                group, plan, tree, onOpen, onToggle, onTodayAction, onMoveToToday, onProgress,
                state, onRepeatAction,
                focusTaskId = returnTarget?.taskId,
                modifier = returnModifier,
                cardModifier = Modifier.animateItem(),
                targets = targets,
                onDelete = { deletion.request(listOf(it.id)) },
                onShowHistory = { repeatHistoryTaskId = it.id },
            )
        }
        if (state.loaded && !state.loadFailed && state.tasks.isNotEmpty()) {
            item(key = "recent-heading") {
                TodayDropRegion(drag, "recent", TodayAction.Defer, Modifier.animateItem()) {
                    TaskSectionHeading("近期任务", plan.recentGroups.size)
                }
            }
            if (plan.recentGroups.isEmpty()) {
                item(key = "recent-empty") {
                    TodayDropRegion(drag, "recent-empty", TodayAction.Defer, Modifier.animateItem()) {
                        QuietRow("今天没有近期任务")
                    }
                }
            }
        }
        items(plan.recentGroups, key = { "group/${it.root.id}" }) { group ->
            TodayDropRegion(drag, "recent/${group.root.id}", TodayAction.Defer, Modifier.animateItem()) { highlighted ->
                TodayTaskCard(
                    group, plan, tree, onOpen, onToggle, onTodayAction, onMoveToToday, onProgress,
                    state, onRepeatAction,
                    targets = targets,
                    dropHighlighted = highlighted,
                    focusTaskId = returnTarget?.taskId,
                    modifier = returnModifier,
                    onDelete = { deletion.request(listOf(it.id)) },
                    onShowHistory = { repeatHistoryTaskId = it.id },
                )
            }
        }
    }
    TodayDragHint(drag)
    repeatHistoryTaskId?.let { id ->
        tree[id]?.let { RepeatHistoryDialog(it, state.repeatHistory[id].orEmpty()) { repeatHistoryTaskId = null } }
    }
}

@Composable
private fun TodayTaskCard(
    group: TodayGroup,
    plan: TodayPlan,
    tree: TaskTree,
    onOpen: (Task) -> Unit,
    onToggle: (Task, Boolean) -> Unit,
    onTodayAction: (Task, TodayAction) -> Unit,
    onMoveToToday: (Task) -> Unit,
    onProgress: (Task, Int) -> Unit,
    state: TodayUiState,
    onRepeatAction: (Task, RepeatAction) -> Unit,
    focusTaskId: String?,
    modifier: Modifier,
    cardModifier: Modifier = Modifier,
    selected: List<String>? = null,
    targets: TaskPressTargets,
    dropHighlighted: Boolean = false,
    onSelect: (Task, Boolean) -> Unit = { _, _ -> },
    onDelete: (Task) -> Unit,
    onShowHistory: (Task) -> Unit,
) {
    val focusedGroup = group.root.id == plan.focusedId
    var collapsed by rememberSaveable(group.root.id) { mutableStateOf(false) }
    val rows = if (selected == null && !collapsed) group.rows else listOf(group.root)
    val rowIds = rows.mapTo(hashSetOf(), Task::id)
    val cardRows = taskCardRows(rows, rowIds, tree)
    Column(cardModifier.animateContentSize(tween(220))) {
        cardRows.forEachIndexed { index, row ->
            key(row.task.id) {
                val task = row.task
                val action = plan.actions(task).firstOrNull { it == TodayAction.Enqueue || it == TodayAction.Defer }
                val canDrag = action == TodayAction.Enqueue || action == TodayAction.Defer && plan.willShowInRecent(task)
                TaskCardItem(
                    row, plan.date, onOpen, onToggle, tree, plan, onTodayAction, onMoveToToday, onProgress,
                    state.repeating[task.id], onRepeatAction, onShowHistory,
                    first = index == 0, last = index == cardRows.lastIndex, highlighted = dropHighlighted,
                    onDelete = if (selected == null) { { onDelete(task) } } else null,
                    selection = selected?.contains(task.id),
                    onSelect = { onSelect(task, it) },
                    focusedGroup = focusedGroup,
                    onToggleSteps = { collapsed = !collapsed },
                    compactCompleted = group.root.done,
                    targets = targets,
                    dragAction = action.takeIf { canDrag },
                    titleModifier = if (task.id == focusTaskId) modifier else Modifier,
                )
            }
        }
    }
}

private enum class ImportanceFilter(val title: String, val value: Importance? = null) {
    All("重要性不限"),
    Critical("关键", Importance.Critical),
    High("优先", Importance.High),
    Normal("常规", Importance.Normal),
    Optional("可选", Importance.Optional),
    Unset("未设置"),
}

private enum class CompletionFilter(val title: String) {
    All("全部任务"), Open("未完成"), Done("已完成"),
}

private enum class TypeFilter(val title: String) {
    All("全部类型"), Once("一次性"), Repeat("重复"),
}

internal fun List<Task>.topLevelTaskCount(): Int = count { it.parentId == null }

@Composable
internal fun TaskListPage(
    state: TodayUiState,
    onNew: () -> Unit,
    onOpen: (Task) -> Unit,
    onToggle: (Task, Boolean) -> Unit,
    onDelete: (List<TaskDeletionRequest>) -> Unit,
    onTodayAction: (Task, TodayAction) -> Unit,
    onMoveToToday: (Task) -> Unit,
    onProgress: (Task, Int) -> Unit,
    onRepeatAction: (Task, RepeatAction) -> Unit,
    management: TaskManagement,
    list: LazyListState,
    modifier: Modifier = Modifier,
    restoreTaskPath: List<String> = emptyList(),
    onFocusRestored: () -> Unit = {},
) {
    val tasks = state.tasks
    val targets = remember(state.date) { TaskPressTargets() }
    var query by rememberSaveable { mutableStateOf("") }
    var importance by rememberSaveable { mutableStateOf(ImportanceFilter.All) }
    var completion by rememberSaveable { mutableStateOf(CompletionFilter.All) }
    var type by rememberSaveable { mutableStateOf(TypeFilter.All) }
    var repeatHistoryTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    val managing = management.active
    val plan = state.plan
    val tree = plan.tree
    val matching = remember(state, query, importance, type) {
        val search = query.trim()
        state.orderedTasks.filter { task ->
            task.title.contains(search, ignoreCase = true) &&
                (importance == ImportanceFilter.All || task.importance == importance.value) &&
                (type == TypeFilter.All || (task.id in state.repeating) == (type == TypeFilter.Repeat))
        }
    }
    val visible = matching.filter { completion == CompletionFilter.All || tree.root(it).done == (completion == CompletionFilter.Done) }
    val reminders = reminderSection(state, today = false, ids = matching.mapTo(hashSetOf(), Task::id),
        future = completion != CompletionFilter.Done, history = completion != CompletionFilter.Open)
    val visibleIds = remember(visible) { visible.mapTo(hashSetOf(), Task::id) }
    val activeCompletionFilter = completion != CompletionFilter.All
    val filtered = activeCompletionFilter || importance != ImportanceFilter.All || type != TypeFilter.All
    val canFold = !filtered && query.isBlank() && !managing
    var folded by rememberSaveable { mutableStateOf(listOf<String>()) }
    val taskRows = remember(visible, tree, folded, canFold) {
        taskCardRows(visible, visibleIds, tree, if (canFold) folded.toSet() else emptySet())
    }
    val selectedIds = management.selected.filter { it in visibleIds }
    LaunchedEffect(visibleIds, state.loaded, state.loadFailed) {
        if (state.loaded && !state.loadFailed) management.selected = management.selected.filter { it in visibleIds }
    }
    val deletion = rememberTaskDeletion(tasks, management, onDelete)
    BackHandler(enabled = managing, onBack = management::clear)
    val returnFocus = remember { FocusRequester() }
    val returnView = remember { BringIntoViewRequester() }
    val returnModifier = Modifier.focusRequester(returnFocus).bringIntoViewRequester(returnView)
    val restoreId = restoreTaskPath.firstOrNull { id -> taskRows.any { it.task.id == id } }
    val returnTarget = if (state.loaded && restoreTaskPath.isNotEmpty()) {
        if (restoreId == null) TaskFocusTarget("filters", 2) else TaskFocusTarget(
            restoreId, 4 + reminders.itemCount + (if (managing) 1 else 0) + taskRows.indexOfFirst { it.task.id == restoreId }, restoreId,
        )
    } else null
    val focusManager = LocalFocusManager.current
    val resetSearch = {
        query = ""
        type = TypeFilter.All
        importance = ImportanceFilter.All
        completion = CompletionFilter.All
        focusManager.clearFocus()
        list.requestScrollToItem(0)
    }
    val restoreFilterFocus = returnTarget?.key == "filters"
    RestoreListFocus(list, returnTarget, returnFocus, returnView, onFocusRestored)
    LazyColumn(
        state = list,
        modifier = modifier.fillMaxSize().imePadding().taskPressLayer(targets),
        contentPadding = pagePadding,
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PageHeading("所有任务", Modifier.weight(1f))
                AnimatedVisibility(filtered || query.isNotBlank()) {
                    TextButton(onClick = resetSearch) { Text("重置") }
                }
            }
        }
        item {
            TaskSearch(query) { query = it }
        }
        item(key = "filters") {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth >= (36.dp + 62.dp * LocalDensity.current.fontScale) * 3) 3 else 1
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = columns) {
                    Box(Modifier.weight(1f)) {
                        ChoiceMenu(type, TypeFilter.entries, { it.title },
                            modifier = Modifier.fillMaxWidth().then(if (restoreFilterFocus && !activeCompletionFilter) returnModifier else Modifier),
                            accessibilityLabel = "任务类型筛选", alignEnd = true, active = type != TypeFilter.All) { type = it }
                    }
                    Box(Modifier.weight(1f)) {
                        ChoiceMenu(importance, ImportanceFilter.entries, { it.title }, Modifier.fillMaxWidth(),
                            accessibilityLabel = "重要性筛选", alignEnd = true, active = importance != ImportanceFilter.All) { importance = it }
                    }
                    Box(Modifier.weight(1f)) {
                        ChoiceMenu(completion, CompletionFilter.entries, { it.title },
                            modifier = Modifier.fillMaxWidth().then(if (restoreFilterFocus && activeCompletionFilter) returnModifier else Modifier),
                            accessibilityLabel = "完成状态筛选", alignEnd = true, active = completion != CompletionFilter.All) { completion = it }
                    }
                }
            }
        }
        reminderItems(reminders, state, onOpen)
        item(key = "tasks-heading") {
            TaskSectionHeading(
                "任务", visible.topLevelTaskCount(), management = management,
                hasManageableItems = visible.isNotEmpty(),
                onNew = onNew.takeIf { state.loaded && !state.loadFailed },
            )
        }
        if (managing) {
            item {
                TaskSelectionBar(selectedIds.size, visible.size, onSelectAll = {
                    management.selected = if (selectedIds.size == visible.size) emptyList() else visible.map(Task::id)
                }, onDelete = { deletion.request(selectedIds) })
            }
        }
        if (visible.isEmpty()) {
            item {
                Box(Modifier.padding(top = 8.dp)) {
                    val noMatch = state.loaded && !state.loadFailed && tasks.isNotEmpty()
                    EmptyPanel(when {
                        !state.loaded -> "正在读取任务"
                        state.loadFailed -> "无法读取本机任务"
                        tasks.isEmpty() -> "这里还没有任务记录"
                        else -> "没有匹配的任务"
                    }, showIllustration = state.loaded && !state.loadFailed,
                        action = if (noMatch) "查看全部任务" else null, onAction = resetSearch)
                }
            }
        }
        itemsIndexed(taskRows, key = { _, row -> row.task.id }) { index, row ->
            val task = row.task
            val first = taskRows.getOrNull(index - 1)?.groupId != row.groupId
            val last = taskRows.getOrNull(index + 1)?.groupId != row.groupId
            TaskCardItem(
                row, state.date, onOpen, onToggle,
                tree, plan, onTodayAction, onMoveToToday, onProgress,
                state.repeating[task.id], onRepeatAction, { repeatHistoryTaskId = it.id },
                first = first, last = last,
                targets = targets,
                modifier = Modifier.animateItem().padding(top = if (first) 8.dp else 0.dp),
                onDelete = if (managing) null else { { deletion.request(listOf(task.id)) } },
                titleModifier = if (returnTarget?.taskId == task.id) returnModifier else Modifier,
                search = query.trim(),
                focusedGroup = row.groupId == plan.focusedId,
                onToggleSteps = if (canFold) {
                    { folded = if (task.id in folded) folded - task.id else folded + task.id }
                } else null,
                selection = if (managing) task.id in selectedIds else null,
                onSelect = { checked ->
                    management.selected = if (checked) selectedIds + task.id else selectedIds - task.id
                },
            )
        }
    }
    repeatHistoryTaskId?.let { id ->
        tree[id]?.let { RepeatHistoryDialog(it, state.repeatHistory[id].orEmpty()) { repeatHistoryTaskId = null } }
    }
}

@Composable
private fun TaskSelectionBar(
    selected: Int, available: Int, onSelectAll: () -> Unit, onDelete: () -> Unit,
    canDelete: Boolean = selected > 0,
    onSkip: (() -> Unit)? = null,
    canSkip: Boolean = false,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text("已选 $selected 项")
        TextButton(onClick = onSelectAll, enabled = available > 0) {
            Text(if (available > 0 && selected == available) "取消全选" else "全选")
        }
        TextButton(onClick = onDelete, enabled = canDelete) { Text("删除选中项") }
        if (onSkip != null) TextButton(onClick = onSkip, enabled = canSkip) { Text("跳过今天") }
    }
}

internal fun highlightedTitle(title: String, search: String, tint: Color): AnnotatedString = buildAnnotatedString {
    append(title)
    if (search.isEmpty()) return@buildAnnotatedString
    val highlight = SpanStyle(background = tint.copy(alpha = 0.19f))
    var index = title.indexOf(search, ignoreCase = true)
    while (index >= 0) {
        addStyle(highlight, index, index + search.length)
        index = title.indexOf(search, startIndex = index + search.length, ignoreCase = true)
    }
}

@Composable
private fun TaskSearch(query: String, onQueryChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val outline by animateColorAsState(if (focused) colors.primary else colors.outlineVariant, tween(160))
    val focus = LocalFocusManager.current
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp).heightIn(min = 48.dp)
            .background(colors.surface, controlShape).border(1.dp, outline, controlShape)
            .padding(start = 10.dp, end = if (query.isEmpty()) 10.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = if (focused) colors.primary else colors.onSurfaceVariant)
        DetailTextInput(
            "搜索任务", query, onQueryChange, Modifier.weight(1f).onFocusChanged { focused = it.hasFocus },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        AnimatedVisibility(query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }) {
                Icon(Icons.Outlined.Close, "清空搜索")
            }
        }
    }
}

@Composable
internal fun PageHeading(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineSmall.copy(fontSize = 28.sp, lineHeight = 36.sp),
        fontWeight = FontWeight.Bold,
    )
}

@Composable
internal fun SectionHeading(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun TaskSectionHeading(
    title: String,
    count: Int,
    modifier: Modifier = Modifier,
    management: TaskManagement? = null,
    hasManageableItems: Boolean = count > 0,
    onNew: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SectionHeading(title)
            if (count > 0 && management?.active != true) {
                AnimatedContent(
                    count,
                    modifier = Modifier.background(colors.primaryContainer, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .clearAndSetSemantics { text = AnnotatedString("$count 项") },
                    transitionSpec = {
                        val direction = if (targetState > initialState) 1 else -1
                        (slideInVertically(tween(190)) { direction * it } + fadeIn(tween(130))) togetherWith
                            (slideOutVertically(tween(160)) { -direction * it } + fadeOut(tween(110)))
                    },
                ) { value ->
                    Text("$value", style = MaterialTheme.typography.labelMedium, color = colors.onPrimaryContainer)
                }
            }
            trailing?.invoke(this)
        }
        if (management != null && (hasManageableItems || management.active)) {
            TextButton(onClick = { if (management.active) management.clear() else management.active = true }) {
                Text(if (management.active) "退出管理" else "管理")
            }
        }
        if (onNew != null) {
            FilledIconButton(onClick = onNew, shape = controlShape) {
                Icon(Icons.Outlined.Add, "添加任务")
            }
        }
    }
}

@Composable
private fun QuietRow(label: String) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(colors.surfaceContainer, controlShape).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_today_start), null, Modifier.size(18.dp), tint = colors.primary)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun EmptyPanel(
    title: String, action: String? = null, hint: String? = null,
    showIllustration: Boolean = true, onAction: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().background(colors.surface, panelShape)
            .border(1.dp, colors.outlineVariant, panelShape).padding(horizontal = 20.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showIllustration) PaperPlane()
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            color = colors.onSurfaceVariant)
        if (action != null) {
            Button(onClick = onAction, modifier = Modifier.padding(top = 6.dp).heightIn(min = 48.dp), shape = CircleShape) {
                if (hint != null) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(action)
            }
        }
    }
}

// Keep each row in the lazy list while drawing one continuous outline for the visible branch.
@Composable
private fun Modifier.taskCardSegment(
    first: Boolean, last: Boolean, focused: Boolean, highlighted: Boolean, completed: Boolean,
): Modifier {
    val colors = MaterialTheme.colorScheme
    val radius = 18.dp
    val top = if (first) radius else 0.dp
    val bottom = if (last) radius else 0.dp
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    val outline by animateColorAsState(when {
        highlighted -> colors.primary
        focused -> focusOutline
        else -> colors.outlineVariant
    }, tween(160))
    val surface by animateColorAsState(when {
        highlighted -> colors.primaryContainer
        completed -> colors.surfaceContainerLow
        !first -> if (focused) lerp(colors.surface, colors.primaryContainer, 0.25f) else colors.surfaceContainerLow
        focused -> lerp(colors.surface, colors.primaryContainer, 0.7f)
        else -> colors.surface
    }, tween(180))
    return fillMaxWidth().clip(shape)
        .background(surface).drawBehind {
            if (focused && first) {
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, colors.surface.copy(alpha = 0.65f))))
                drawRoundRect(colors.primary, Offset(0f, 14.dp.toPx()), Size(4.dp.toPx(), size.height - 28.dp.toPx()),
                    CornerRadius(2.dp.toPx()))
            }
            val stroke = 1.dp.toPx()
            // Extend unrounded ends beyond the clip so there are no seams between rows.
            val inset = stroke / 2
            val start = if (first) inset else -radius.toPx()
            val end = if (last) size.height - inset else size.height + radius.toPx()
            drawRoundRect(
                outline, topLeft = Offset(inset, start),
                size = Size(size.width - stroke, end - start),
                cornerRadius = CornerRadius(radius.toPx() - inset), style = Stroke(stroke),
            )
        }
}

@Composable
private fun TaskCardItem(
    row: TaskCardRow,
    today: LocalDate,
    onOpen: (Task) -> Unit,
    onToggle: (Task, Boolean) -> Unit,
    tree: TaskTree,
    plan: TodayPlan,
    onTodayAction: (Task, TodayAction) -> Unit,
    onMoveToToday: (Task) -> Unit,
    onProgress: (Task, Int) -> Unit,
    repeat: RepeatStatus?,
    onRepeatAction: (Task, RepeatAction) -> Unit,
    onShowHistory: (Task) -> Unit,
    first: Boolean,
    last: Boolean,
    onDelete: (() -> Unit)?,
    targets: TaskPressTargets,
    dragAction: TodayAction? = null,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    highlighted: Boolean = false,
    selection: Boolean? = null,
    onSelect: (Boolean) -> Unit = {},
    focusedGroup: Boolean = false,
    compactCompleted: Boolean = false,
    search: String = "",
    onToggleSteps: (() -> Unit)? = null,
) {
    var confirmStop by key(today, repeat?.due) { rememberSaveable { mutableStateOf(false) } }
    val task = row.task
    val kind = if (task.parentId == null) "任务" else "步骤"
    val parentTitle = if (row.showParent) task.parentId?.let { tree[it]?.title } else null
    val locked = selection == null && (tree.hasCompletedAncestor(task) || repeat?.canAct == false)
    val staticRepeat = repeat?.takeIf { selection == null && (it.stopped || !it.canAct && !task.done) }
    val availability = staticRepeat?.let {
        when {
            it.stopped || it.skipped -> null
            it.due == null && it.nextDue != null -> "未到应做日"
            it.ended -> "重复已结束"
            plan.arrangement(tree.root(task))?.deferred == true -> "已移到近期任务"
            else -> null
        }
    }
    val checkboxLabel = when {
        selection != null -> "选择$kind"
        task.done -> "恢复$kind"
        else -> "完成$kind"
    }
    val rowState = if (focusedGroup && task.id == plan.focusedId) "已聚焦" else availability
    val colors = MaterialTheme.colorScheme
    val isStep = task.parentId != null
    val rowMinHeight = if (isStep) stepRowHeight else TaskStatusTargetSize
    val hasSteps = !isStep && tree.hasSteps(task)
    val showProgress = !compactCompleted && selection == null && !isStep && (hasSteps || task.showProgress)
    val titleStyle = if (isStep) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp)
    val titleHeight = with(LocalDensity.current) { titleStyle.lineHeight.toDp() }
    val badgeHeight = with(LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp() + 2.dp }
    val verticalPadding = if (isStep) 2.dp else ((TaskStatusTargetSize - titleHeight) / 2).coerceAtLeast(4.dp)
    val lineArrangement = Arrangement.spacedBy(if (isStep) 0.dp else taskCardLineSpacing, Alignment.CenterVertically)
    val branchColor = if (focusedGroup) focusOutline else colors.outlineVariant
    var menu by remember(today, repeat?.due, selection) { mutableStateOf(false) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    var buttonOrigin by remember { mutableStateOf(Offset.Zero) }
    val titleArea = if (onDelete == null) titleModifier else {
        titleModifier.taskPressTarget(targets, task, dragAction) {
            touch = it - buttonOrigin
            menu = true
        }
    }
    Row(
        modifier.taskCardSegment(first, last, focusedGroup, highlighted || selection == true, task.done)
            .padding(top = if (isStep && first) 6.dp else 0.dp, bottom = if (isStep && last) 6.dp else 0.dp)
            .taskCardBranch(row, branchColor, statusTopAligned = !isStep)
            .padding(start = row.startPadding, end = 4.dp),
        verticalAlignment = if (isStep) Alignment.CenterVertically else Alignment.Top,
    ) {
        if (staticRepeat != null) {
            val marker = when {
                staticRepeat.stopped -> "‖"
                staticRepeat.skipped -> "–"
                else -> "•"
            }
            Box(Modifier.size(TaskStatusTargetSize, rowMinHeight), contentAlignment = Alignment.Center) {
                Text(
                    marker, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        } else {
            val checked = selection ?: task.done
            val haptics = LocalHapticFeedback.current
            Box(
                Modifier.size(TaskStatusTargetSize, rowMinHeight).clip(RoundedCornerShape(8.dp)).toggleable(checked, enabled = !locked,
                    role = Role.Checkbox, onValueChange = {
                        if (selection != null) onSelect(it) else {
                            haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                            onToggle(task, it)
                        }
                    })
                    .semantics {
                        contentDescription = "$checkboxLabel ${task.title}"
                        if (locked) {
                            stateDescription = if (tree.hasCompletedAncestor(task)) "已完成，请先恢复上级" else "该轮已完成"
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                key(selection != null) { TaskCheckMark(checked, locked, isStep && selection == null) }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = lineArrangement) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(min = if (showProgress) 0.dp else rowMinHeight)
                    .then(titleArea)
                    .clickable { if (selection != null) onSelect(!selection) else onOpen(task) }
                    .semantics { if (rowState != null) stateDescription = rowState }
                    .padding(top = verticalPadding, bottom = if (showProgress) 0.dp else verticalPadding),
                verticalArrangement = lineArrangement,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val muted = task.done && selection == null
                    val titleColor by animateColorAsState(when {
                        muted -> colors.onSurfaceVariant
                        focusedGroup && !isStep -> colors.onPrimaryContainer
                        else -> colors.onSurface
                    })
                    Text(
                        remember(task.title, search, colors.primary) {
                            highlightedTitle(task.title, search, colors.primary)
                        }, Modifier.weight(1f, fill = false),
                        style = titleStyle.copy(lineBreak = LineBreak.Heading),
                        color = titleColor, textDecoration = if (muted) TextDecoration.LineThrough else null,
                        fontWeight = if (isStep) FontWeight.Normal else FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    task.importance?.let {
                        val tint = it.labelColor()
                        Text(it.displayLabel(), modifier = Modifier.padding(top = ((titleHeight - badgeHeight) / 2).coerceAtLeast(0.dp))
                            .background(tint.copy(alpha = 0.1f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp), color = tint, style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (!compactCompleted && repeat != null && !isStep) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            Modifier.background(colors.onPrimaryContainer.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Refresh, null, Modifier.size(12.dp), tint = colors.onPrimaryContainer)
                            Text("重复", style = MaterialTheme.typography.labelSmall, color = colors.onPrimaryContainer)
                        }
                        RepeatDates(task, repeat, today, compact = true)
                    }
                }
                if (parentTitle != null) {
                    Text("上级 $parentTitle", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                if (!compactCompleted) TaskScheduleSummary(task, today, repeat, plan.arrangement(task), task.id == plan.focusedId)
            }
            if (showProgress) {
                TaskProgressRow(task.title, tree.percent(task), Modifier.padding(bottom = if (last) verticalPadding else 4.dp)) {
                    if (hasSteps && onToggleSteps != null) {
                        StepToggle(task.title, tree.directSteps(task), row.hasVisibleChildren, onToggleSteps)
                    } else if (repeat?.canAct != false && !hasSteps) {
                        key(today, repeat?.due) {
                            ProgressStageMenu(task.title, task.progress, compact = true) { onProgress(task, it) }
                        }
                    }
                }
            }
        }
        if (onDelete != null) key(today, repeat?.due) {
            Box(Modifier.onGloballyPositioned { buttonOrigin = it.positionInRoot() }) {
                IconButton(onClick = { touch = null; menu = true }, modifier = Modifier.height(rowMinHeight)) {
                    Icon(Icons.Outlined.MoreVert, "${task.title}的更多操作", Modifier.rotate(90f),
                        tint = colors.onSurfaceVariant)
                }
                // Give DropdownMenu a point-sized anchor so it can flip sides near the screen edges.
                val anchor = touch?.let { point -> Modifier.absoluteOffset { point.round() } } ?: Modifier.matchParentSize()
                Box(anchor) {
                    DropdownMenu(menu, onDismissRequest = { menu = false }, shape = panelShape, containerColor = colors.surface) {
                        DropdownMenuItem(
                            text = { Text("编辑$kind") },
                            leadingIcon = { DetailIcon(Icons.Outlined.Edit) },
                            onClick = { menu = false; onOpen(task) },
                        )
                        if (task.canMoveToToday(today)) {
                            DropdownMenuItem(
                                text = { Text("移动到今天") },
                                leadingIcon = { DetailIcon(Icons.Outlined.DateRange) },
                                onClick = { menu = false; onMoveToToday(task) },
                            )
                        }
                        plan.actions(task).forEach { action ->
                            DropdownMenuItem(
                                text = { Text(action.label(task.id == plan.focusedId, plan.willShowInRecent(task))) },
                                leadingIcon = {
                                    val icon = when (action) {
                                        TodayAction.Enqueue -> Icons.Outlined.Add
                                        TodayAction.Defer -> Icons.Outlined.Close
                                        TodayAction.Focus -> Icons.Outlined.Star
                                        TodayAction.Earlier, TodayAction.Later -> Icons.Outlined.KeyboardArrowDown
                                    }
                                    Icon(icon, null, Modifier.size(18.dp).rotate(if (action == TodayAction.Earlier) 180f else 0f),
                                        tint = colors.onSurfaceVariant)
                                },
                                onClick = {
                                    menu = false
                                    onTodayAction(task, action)
                                },
                            )
                        }
                        if (repeat != null && task.parentId == null) {
                            if (!task.done && repeat.due == today && repeat.canAct) {
                                DropdownMenuItem(
                                    text = { Text("跳过今天") },
                                    leadingIcon = { DetailIcon(Icons.Outlined.DateRange) },
                                    onClick = { menu = false; onRepeatAction(task, RepeatAction.Skip) },
                                )
                            } else if (repeat.directlySkipped && !repeat.stopped) {
                                DropdownMenuItem(
                                    text = { Text("撤销跳过") },
                                    leadingIcon = { DetailIcon(Icons.Outlined.Refresh) },
                                    onClick = { menu = false; onRepeatAction(task, RepeatAction.UndoSkip) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("查看完成记录") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_history), null, Modifier.size(18.dp)) },
                                onClick = { menu = false; onShowHistory(task) },
                            )
                            DropdownMenuItem(
                                text = { Text(if (repeat.stopped) "恢复重复" else "停止重复") },
                                leadingIcon = { DetailIcon(Icons.Outlined.Refresh) },
                                onClick = {
                                    menu = false
                                    if (repeat.stopped) onRepeatAction(task, RepeatAction.Resume) else confirmStop = true
                                },
                            )
                        }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        DropdownMenuItem(
                            text = { Text("删除$kind", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp), tint = colors.error) },
                            onClick = { menu = false; onDelete() },
                        )
                    }
                }
            }
        }
    }
    if (confirmStop) {
        TaskConfirmationDialog("停止重复", "停止", onDismiss = { confirmStop = false }, onConfirm = {
            confirmStop = false
            onRepeatAction(task, RepeatAction.Stop)
        }) {
            item { Text("停止后续重复安排。已有完成记录会保留。") }
            item { Text(task.title) }
        }
    }
}

@Composable
private fun StepToggle(title: String, steps: List<Task>, expanded: Boolean, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(190))
    val done = steps.count { it.done }
    Row(
        Modifier.clip(controlShape).clickable(role = Role.Button,
            onClickLabel = if (expanded) "收起步骤" else "展开步骤", onClick = toggle)
            .semantics {
                contentDescription = "$title 的步骤"
                stateDescription = "${if (expanded) "已展开" else "已收起"}，共 ${steps.size} 步，已完成 $done 步"
            }.heightIn(min = 32.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text("步骤 $done/${steps.size}", Modifier.clearAndSetSemantics { },
            style = MaterialTheme.typography.labelMedium, color = colors.primary)
        Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(16.dp).rotate(angle), tint = colors.primary)
    }
}

@Composable
private fun TaskCheckMark(checked: Boolean, locked: Boolean, step: Boolean) {
    val colors = MaterialTheme.colorScheme
    val mark by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.68f, stiffness = 590f))
    val ripple by animateFloatAsState(if (checked) 1f else 0f, tween(380))
    val shape = if (step) RoundedCornerShape(5.dp) else CircleShape
    val active = if (locked) colors.onSurfaceVariant else colors.primary
    val tint = lerp(colors.outline, active, mark.coerceIn(0f, 1f))
    Box(
        Modifier.size(if (step) 17.dp else TaskStatusMarkSize)
            .drawBehind {
                if (checked && ripple < 1f) {
                    drawCircle(active.copy(alpha = (1f - ripple) * 0.5f),
                        radius = size.minDimension / 2 + ripple * 7.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                }
            }
            .border(1.5.dp, tint, shape)
            .background(active.copy(alpha = mark.coerceIn(0f, 1f)), shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Outlined.Check, null,
            Modifier.size(if (step) 14.dp else 16.dp).graphicsLayer {
                scaleX = mark
                scaleY = mark
                alpha = mark.coerceIn(0f, 1f)
            },
            tint = if (locked) colors.surface else colors.onPrimary,
        )
    }
}

@Composable
internal fun TaskConfirmationDialog(
    title: String, confirmLabel: String,
    onDismiss: () -> Unit, onConfirm: () -> Unit,
    busy: Boolean = false, canConfirm: Boolean = true,
    content: LazyListScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            LazyColumn(
                Modifier.heightIn(max = 220.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = content,
            )
        },
        confirmButton = {
            TextButton(enabled = !busy && canConfirm, onClick = onConfirm) {
                Text(confirmLabel, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } },
    )
}

private fun LocalDate.repeatSummaryDate(today: LocalDate): String =
    if (year == today.year) format(monthDayFormat) else toString()

private fun RepeatRule.summaryLabel(today: LocalDate): String = when (frequency) {
    RepeatFrequency.Daily -> displayLabel()
    RepeatFrequency.Weekly -> {
        val days = weekdays.sorted()
        val names = days.map { "一二三四五六日"[it.ordinal] }
        if (days.size > 1 && days.last().ordinal - days.first().ordinal == days.lastIndex) {
            "周${names.first()}至周${names.last()}"
        } else {
            names.joinToString("、", prefix = "周")
        }
    }
    RepeatFrequency.DateRange -> if (start != null && end != null) {
        "${start.repeatSummaryDate(today)}至${end.repeatSummaryDate(today)}每天"
    } else {
        displayLabel()
    }
}

@Composable
internal fun RepeatDates(task: Task, repeat: RepeatStatus, today: LocalDate, compact: Boolean = false) {
    val rule = task.repeatSchedule?.rule
    val typeLabel = if (compact) rule?.summaryLabel(today) else "重复"
    val spokenTypeLabel = if (compact) rule?.displayLabel() else typeLabel
    val overdue = repeat.due?.takeIf { it < today && !task.done && !repeat.skipped && !repeat.stopped }
    val completion = if (repeat.due == today) "今日已完成" else "本轮已完成"
    val status = when {
        repeat.stopped -> if (task.done) "已停止 · $completion" else "已停止"
        repeat.skipped -> if (repeat.due == today) "已跳过今天" else "本轮已跳过"
        task.done -> completion
        repeat.due == today -> "今天应做"
        else -> null
    }
    val nextDue = repeat.nextDue.takeUnless { compact }
    val ended = "重复已结束".takeIf { repeat.ended }
    val next = nextDue?.let { "下次 $it" } ?: ended
    if (typeLabel == null && overdue == null && status == null && next == null) return
    val colors = MaterialTheme.colorScheme
    Text(
        text = buildAnnotatedString {
            if (typeLabel != null) append(typeLabel)
            if (overdue != null) {
                if (length > 0) append(" · ")
                withStyle(SpanStyle(color = colors.error)) {
                    append(if (compact) overdue.repeatSummaryDate(today) else overdue.toString())
                }
                append(" 应做 · 逾期")
            } else if (status != null) {
                if (length > 0) append(" · ")
                append(status)
            }
            if (next != null) {
                if (length > 0) append(" · ")
                append(next)
            }
        },
        modifier = Modifier.clearAndSetSemantics {
            text = AnnotatedString(listOfNotNull(
                spokenTypeLabel,
                overdue?.let { "${it.spokenDate()}应做，逾期" } ?: status,
                nextDue?.let { "下次应做${it.spokenDate()}" } ?: ended,
            ).joinToString("，"))
        },
        style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant,
    )
}

@Composable
internal fun RepeatHistoryDialog(task: Task, history: List<RepeatEvent>, onDismiss: () -> Unit) {
    val entries = remember(history) { history.sortedByDescending(RepeatEvent::due) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("完成记录") },
        text = {
            LazyColumn(
                Modifier.heightIn(max = 260.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    Text(
                        task.title,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                item { Text("累计完成 ${entries.size} 次", Modifier.semantics { heading() }) }
                items(entries, key = { it.due.toEpochDay() }) { event ->
                    val completedOn = requireNotNull(event.completedOn)
                    val onDueDate = event.due == completedOn
                    val displayedDate = if (onDueDate) "${event.due}" else "${event.due} 应做 · $completedOn 勾选"
                    val spokenDate = if (onDueDate) {
                        "${event.due.spokenDate()}完成"
                    } else {
                        "${event.due.spokenDate()}应做，${completedOn.spokenDate()}勾选"
                    }
                    Text(displayedDate, Modifier.clearAndSetSemantics { text = AnnotatedString(spokenDate) })
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

internal fun TaskArrangement.scopeLabel(today: LocalDate): String = when {
    deferred -> "暂移范围 $scope"
    date < today -> "${date.spokenDate()}排入 · $scope"
    else -> "今日范围  $scope"
}

internal fun LocalDate.spokenDate(): String = format(spokenDateFormat)

@Composable
private fun TaskScheduleSummary(task: Task, today: LocalDate, repeat: RepeatStatus?, arrangement: TaskArrangement?, focused: Boolean) {
    val carriedDate = arrangement?.date?.takeIf { it < today }
    val scope = arrangement?.let {
        when {
            it.deferred && it.scope == task.title -> "已暂移"
            it.deferred -> it.scopeLabel(today)
            it.scope == task.title && repeat == null && carriedDate == null && !focused -> "今日"
            it.scope == task.title -> null
            else -> it.scope
        }
    }
    if (!focused && task.expectedStart == null && task.expectedEnd == null && carriedDate == null && scope == null) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (focused) {
            val tint = MaterialTheme.colorScheme.primary
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(Icons.Outlined.Star, null, Modifier.size(14.dp), tint = tint)
                Text("聚焦中", style = MaterialTheme.typography.labelMedium, color = tint)
            }
        }
        TaskDates(task, today)
        if (carriedDate != null) {
            val tint = carriedArrangementColor
            Text(
                "${carriedDate.monthValue}月${carriedDate.dayOfMonth}日排入",
                modifier = Modifier.background(tint.copy(alpha = 0.10f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp)
                    .clearAndSetSemantics { text = AnnotatedString("${carriedDate.spokenDate()}排入待推进") },
                color = tint, style = MaterialTheme.typography.labelSmall,
            )
        }
        if (scope != null) {
            Text(scope, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TaskDates(task: Task, today: LocalDate) {
    val start = task.expectedStart ?: task.expectedEnd ?: return
    val end = task.expectedEnd ?: start
    val overdue = end < today
    val pattern = if (start.year == today.year && end.year == today.year) monthDayFormat else compactDateFormat
    val first = start.format(pattern)
    val displayedRange = if (start == end) first else "$first → ${end.format(pattern)}"
    val spokenRange = if (start == end) start.spokenDate() else "${start.spokenDate()}至${end.spokenDate()}"
    Text(
        text = displayedRange + if (overdue) " · 逾期" else "",
        modifier = Modifier.clearAndSetSemantics {
            text = AnnotatedString("预计日期 $spokenRange" + if (overdue) "，逾期" else "")
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun TodayAction.label(focused: Boolean, recentAfterDefer: Boolean): String = when (this) {
    TodayAction.Enqueue -> "加入待推进"
    TodayAction.Defer -> if (recentAfterDefer) "移到近期任务" else "移出待推进"
    TodayAction.Focus -> if (focused) "取消聚焦" else "聚焦"
    TodayAction.Earlier -> "上移"
    TodayAction.Later -> "下移"
}

internal val progressLabels = listOf("还未开始", "完成一小部分", "完成一半", "完成大半", "完成")

private fun progressName(title: String, label: String) = if (title.isBlank()) label else "$title 的$label"

private fun Modifier.taskProgressSemantics(title: String, percent: Int) = semantics {
    contentDescription = progressName(title, "进度")
    progressBarRangeInfo = ProgressBarRangeInfo(percent.toFloat(), 0f..100f)
}

@Composable
internal fun ProgressStageMenu(title: String, progress: Int, compact: Boolean = false, onChange: (Int) -> Unit) = ChoiceMenu(
    progress, progressLabels.indices.toList(), { progressLabels[it] },
    accessibilityLabel = progressName(title, "进度档位"), outlined = false, compact = compact, onChange = onChange,
)

@Composable
internal fun TaskProgressBar(title: String, percent: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val fill by animateFloatAsState(percent / 100f, tween(320))
    LinearProgressIndicator(
        progress = { fill },
        modifier = modifier.height(6.dp).taskProgressSemantics(title, percent),
        trackColor = colors.primary.copy(alpha = 0.15f),
        strokeCap = StrokeCap.Round,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

@Composable
internal fun TaskProgressRow(title: String, percent: Int, modifier: Modifier = Modifier, control: @Composable () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).width(96.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TaskProgressBar(title, percent, Modifier.weight(1f))
            Text("$percent%", Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
        control()
    }
}

private class TaskDeletion(val request: (List<String>) -> Unit)

internal val TaskDeletionRequestsSaver = Saver<List<TaskDeletionRequest>, Bundle>(
    save = { requests ->
        val references = requests.flatMap { listOf(it.task) + it.descendants }
        Bundle().apply {
            putStringArrayList("ids", ArrayList(references.map(TaskReference::id)))
            putLongArray("versions", references.map(TaskReference::version).toLongArray())
            putIntArray("sizes", requests.map { 1 + it.descendants.size }.toIntArray())
        }
    },
    restore = { bundle ->
        val references = requireNotNull(bundle.getStringArrayList("ids"))
            .zip(requireNotNull(bundle.getLongArray("versions")).asList(), ::TaskReference)
            .iterator()
        requireNotNull(bundle.getIntArray("sizes")).map { size ->
            TaskDeletionRequest(references.next(), List(size - 1) { references.next() })
        }
    },
)

@Composable
private fun rememberTaskDeletion(
    tasks: List<Task>,
    management: TaskManagement,
    onDelete: (List<TaskDeletionRequest>) -> Unit,
): TaskDeletion {
    var pending by rememberSaveable(stateSaver = TaskDeletionRequestsSaver) { mutableStateOf(emptyList<TaskDeletionRequest>()) }
    val deleting = management.deleting.isNotEmpty()
    val confirmation = if (deleting) management.deleting else pending
    if (confirmation.isNotEmpty()) {
        val selected = confirmation.mapTo(hashSetOf()) { it.task.id }
        val names = tasks.filter { task -> task.id in selected }
        val descendantCount = confirmation.sumOf { it.descendants.size }
        TaskConfirmationDialog(
            title = if (names.singleOrNull()?.parentId != null) "删除步骤" else "删除任务",
            confirmLabel = if (deleting) "正在删除" else "删除",
            onDismiss = { pending = emptyList() },
            onConfirm = {
                onDelete(pending)
                pending = emptyList()
            },
            busy = deleting,
            canConfirm = names.isNotEmpty(),
        ) {
            item {
                if (names.size > 1) Text("将删除 ${names.size} 项")
                if (descendantCount > 0) Text("含 $descendantCount 个下级步骤")
                Text("所选项及其下级步骤、关联安排和完成记录将一并删除。")
            }
            items(names, key = Task::id) { Text(it.title) }
        }
    }
    return TaskDeletion { ids ->
        val tree = TaskTree(tasks)
        pending = tree.independentSelections(ids.toSet()).map(tree::deletionRequest)
    }
}

@Composable
internal fun <T> ChoiceMenu(
    value: T, options: List<T>, label: (T) -> String,
    modifier: Modifier = Modifier,
    indicatorColor: Color? = null,
    accessibilityLabel: String? = null,
    alignEnd: Boolean = false,
    outlined: Boolean = true,
    compact: Boolean = false,
    active: Boolean = false,
    placeholder: String? = null,
    onChange: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = if (value == null && placeholder != null) placeholder else label(value)
    val colors = MaterialTheme.colorScheme
    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180))
    val buttonSemantics = if (accessibilityLabel == null) Modifier else Modifier.semantics {
        contentDescription = accessibilityLabel
        stateDescription = label(value)
    }
    val labelSemantics = if (accessibilityLabel == null) Modifier else Modifier.clearAndSetSemantics { }
    Box {
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides
                if (compact) 0.dp else LocalMinimumInteractiveComponentSize.current,
        ) {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = modifier.then(if (compact) Modifier.heightIn(min = 16.dp) else Modifier).then(buttonSemantics),
                shape = if (indicatorColor == null) controlShape else CircleShape,
                contentPadding = PaddingValues(horizontal = if (compact) 2.dp else 10.dp, vertical = if (compact) 0.dp else 4.dp),
                border = if (outlined && indicatorColor == null && !active) BorderStroke(1.dp, colors.outlineVariant) else null,
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = when {
                        active -> colors.primaryContainer
                        outlined -> colors.surface
                        else -> Color.Transparent
                    },
                    contentColor = if (active || !outlined || indicatorColor != null) colors.primary else colors.onSurfaceVariant,
                ),
            ) {
                if (indicatorColor != null) {
                    Box(Modifier.size(8.dp).background(indicatorColor, CircleShape))
                    Spacer(Modifier.size(8.dp))
                }
                Text(currentLabel, modifier = Modifier.weight(1f, fill = alignEnd).then(labelSemantics),
                    style = MaterialTheme.typography.labelMedium)
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp).rotate(angle))
            }
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    trailingIcon = { if (option == value) Icon(Icons.Outlined.Check, null, tint = colors.primary) },
                    modifier = if (option == value) Modifier.semantics { selected = true } else Modifier,
                    onClick = {
                        expanded = false
                        onChange(option)
                    },
                )
            }
        }
    }
}

private data class TaskFocusTarget(val key: String, val index: Int, val taskId: String? = null)

@Composable
private fun RestoreListFocus(
    list: LazyListState,
    target: TaskFocusTarget?,
    focus: FocusRequester,
    view: BringIntoViewRequester,
    onRestored: () -> Unit,
) {
    LaunchedEffect(target) {
        if (target == null) return@LaunchedEffect
        withFrameNanos {}
        if (list.layoutInfo.visibleItemsInfo.none { it.key == target.key }) list.scrollToItem(target.index)
        withFrameNanos {}
        view.bringIntoView()
        focus.requestFocus()
        onRestored()
    }
}
