package com.pace.app.ui

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pace.app.R
import com.pace.app.displayLabel
import com.pace.app.data.DeleteTasksResult
import com.pace.app.data.Energy
import com.pace.app.data.statusLabel
import com.pace.app.domain.Arrangement as TaskArrangement
import com.pace.app.domain.Importance
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.RepeatEvent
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
import kotlinx.coroutines.launch

private val spokenDateFormat = DateTimeFormatter.ofPattern("uuuu年M月d日")
private val compactDateFormat = DateTimeFormatter.ofPattern("uu-MM-dd")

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
    onNew: () -> Unit,
    onOpen: (Task) -> Unit,
    onToggle: (Task, Boolean) -> Unit,
    onDelete: (List<TaskDeletionRequest>) -> Unit,
    onTodayAction: (Task, TodayAction) -> Unit,
    onProgress: (Task, Int) -> Unit,
    onRepeatAction: (Task, RepeatAction) -> Unit,
    onSkipSelected: (List<TaskReference>) -> Unit,
    management: TaskManagement,
    restoreTaskPath: List<String> = emptyList(),
    onFocusRestored: () -> Unit = {},
) {
    var completedExpanded by rememberSaveable(state.date) { mutableStateOf(false) }
    var historyExpanded by rememberSaveable(state.date) { mutableStateOf(false) }
    var repeatHistoryTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    val managing = management.active
    val plan = state.plan
    val tree = plan.tree
    val drag = remember(state.date) { TodayDrag() }
    val manageable = remember(plan) { plan.pendingGroups.flatMap(TodayGroup::assigned).mapTo(hashSetOf(), Task::id) }
    val selectedIds = management.selected.filter { it in manageable }
    LaunchedEffect(manageable, state.loaded, state.loadFailed) {
        if (state.loaded && !state.loadFailed) management.selected = management.selected.filter { it in manageable }
    }
    BackHandler(enabled = managing, onBack = management::clear)
    val deletion = rememberTaskDeletion(state.tasks, management, onDelete)
    val list = rememberLazyListState()
    val returnFocus = remember { FocusRequester() }
    val returnView = remember { BringIntoViewRequester() }
    val returnModifier = Modifier.focusRequester(returnFocus).bringIntoViewRequester(returnView)
    val recentVisible = plan.recentGroups.isNotEmpty() || drag.action == TodayAction.Defer
    val pendingStart = 3 + (if (plan.pendingGroups.isEmpty()) 1 else 0) + (if (managing) 1 else 0)
    val recentStart = pendingStart + plan.pendingGroups.size + (if (recentVisible) 1 else 0)
    val completedHeader = recentStart + plan.recentGroups.size
    val returnTarget = if (state.loaded && restoreTaskPath.isNotEmpty()) {
        val groups = buildList {
            plan.pendingGroups.forEachIndexed { index, group ->
                add(group to TaskFocusTarget("pending/${group.root.id}", pendingStart + index))
            }
            plan.recentGroups.forEachIndexed { index, group ->
                add(group to TaskFocusTarget("recent/${group.root.id}", recentStart + index))
            }
            if (completedExpanded) plan.completedGroups.forEachIndexed { index, group ->
                add(group to TaskFocusTarget("completed/${group.root.id}", completedHeader + 1 + index))
            }
        }
        restoreTaskPath.firstNotNullOfOrNull { id ->
            groups.firstOrNull { (group, _) -> group.rows.any { it.id == id } }?.second?.copy(taskId = id)
        } ?: if (plan.completedGroups.any { group -> group.rows.any { it.id in restoreTaskPath } }) {
            TaskFocusTarget("completed-heading", completedHeader)
        } else {
            TaskFocusTarget("pending-heading", 2)
        }
    } else null
    RestoreListFocus(list, returnTarget, returnFocus, returnView, onFocusRestored)
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().todayDragLayer(drag, list, onTodayAction),
        userScrollEnabled = drag.action == null,
        contentPadding = pagePadding,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    PageHeading("今日任务", Modifier.semantics { stateDescription = state.date.spokenDate() })
                    val colors = MaterialTheme.colorScheme
                    val dot = when (energy) {
                        Energy.High, Energy.Steady -> colors.primary
                        else -> colors.outline
                    }
                    ChoiceMenu(
                        energy, listOf(null) + Energy.entries, { it.statusLabel },
                        indicatorColor = dot, onChange = onEnergyChange,
                    )
                }
            }
        }
        item { HorizontalDivider() }
        item(key = "pending-heading") {
            TodayDropRegion(drag, "pending", TodayAction.Enqueue) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TodaySectionHeading(
                        "待推进",
                        (if (returnTarget?.key == "pending-heading") returnModifier
                        else Modifier).focusable(),
                    )
                    Row {
                        if (manageable.isNotEmpty() || managing) {
                            TextButton(onClick = { if (managing) management.clear() else management.active = true }) {
                                Text(if (managing) "退出管理" else "管理")
                            }
                        }
                        if (state.tasks.isNotEmpty()) {
                            IconButton(onClick = onNew) { Icon(Icons.Outlined.Add, "添加任务") }
                        }
                    }
                }
            }
        }
        if (plan.pendingGroups.isEmpty()) {
            item {
                when {
                    !state.loaded -> Text("正在读取任务")
                    state.loadFailed -> Text("无法读取本机任务", color = MaterialTheme.colorScheme.error)
                    state.tasks.isEmpty() -> EmptyPanel("给今天一个开始", action = "记下一件事", onAction = onNew,
                        hint = "新建任务后，可以通过任务菜单加入待推进。")
                    plan.completedGroups.isNotEmpty() && plan.recentGroups.isEmpty() ->
                        Text("今天的安排已完成", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> Text("今天还没有待推进的安排", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        items(plan.pendingGroups, key = { "pending/${it.root.id}" }) { group ->
            TodayDropRegion(drag, "pending/${group.root.id}", TodayAction.Enqueue) {
                TodayTaskCard(
                    group, plan, tree, onOpen, onToggle, onTodayAction, onProgress,
                    state, onRepeatAction,
                    if (managing) selectedIds else null,
                    drag = drag,
                    dropHighlighted = drag.over("pending/${group.root.id}"),
                    focusTaskId = returnTarget?.taskId,
                    returnModifier = returnModifier,
                    onSelect = { task, checked ->
                        management.selected = if (checked) selectedIds + task.id else selectedIds - task.id
                    },
                    onDelete = { deletion.request(listOf(it.id)) },
                    onShowHistory = { repeatHistoryTaskId = it.id },
                )
            }
        }
        if (recentVisible) {
            item {
                TodayDropRegion(drag, "recent", TodayAction.Defer) {
                    Box(Modifier.padding(top = 6.dp)) { TodaySectionHeading("近期任务") }
                }
            }
            items(plan.recentGroups, key = { "recent/${it.root.id}" }) { group ->
                TodayDropRegion(drag, "recent/${group.root.id}", TodayAction.Defer) {
                    TodayTaskCard(
                        group, plan, tree, onOpen, onToggle, onTodayAction, onProgress,
                        state, onRepeatAction,
                        drag = drag,
                        dropHighlighted = drag.over("recent/${group.root.id}"),
                        focusTaskId = returnTarget?.taskId,
                        returnModifier = returnModifier,
                        onDelete = { deletion.request(listOf(it.id)) },
                        onShowHistory = { repeatHistoryTaskId = it.id },
                    )
                }
            }
        }
        item(key = "completed-heading") {
            TodayDisclosure(
                "今日已完成",
                plan.completedGroups.sumOf { it.assigned.size },
                completedExpanded,
                modifier = if (returnTarget?.key == "completed-heading") returnModifier else Modifier,
            ) { completedExpanded = !completedExpanded }
            if (completedExpanded && plan.completedGroups.isEmpty()) {
                Text("今天还没有已完成的任务", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (completedExpanded) {
            items(plan.completedGroups, key = { "completed/${it.root.id}" }) { group ->
                TodayTaskCard(
                    group, plan, tree, onOpen, onToggle, onTodayAction, onProgress,
                    state, onRepeatAction,
                    focusTaskId = returnTarget?.taskId,
                    returnModifier = returnModifier,
                    onDelete = { deletion.request(listOf(it.id)) },
                    onShowHistory = { repeatHistoryTaskId = it.id },
                )
            }
        }
        if (plan.outstandingPast.isNotEmpty()) {
            item(key = "past-heading") {
                TodayDisclosure("历史待处理", plan.outstandingPast.size, historyExpanded, actionLabel = "历史安排") {
                    historyExpanded = !historyExpanded
                }
            }
            if (historyExpanded) {
                items(plan.outstandingPast, key = { "past/${it.date}/${it.taskId}" }) { entry ->
                    val task = tree[entry.taskId] ?: return@items
                    TaskCardFrame {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                                Text(task.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (entry.scope.isBlank() || entry.scope == task.title) entry.date.toString()
                                    else "${entry.date} · ${entry.scope}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (plan.arrangement(task)?.deferred == false) {
                                Text("今日已安排", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (!managing && TodayAction.Enqueue in plan.actions(task)) {
                                TextButton(
                                    onClick = { onTodayAction(task, TodayAction.Enqueue) },
                                    modifier = Modifier.semantics { contentDescription = "将${task.title}加入待推进" },
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) { Text("加入待推进") }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(72.dp)) }
    }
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
    onProgress: (Task, Int) -> Unit,
    state: TodayUiState,
    onRepeatAction: (Task, RepeatAction) -> Unit,
    selected: List<String>? = null,
    drag: TodayDrag? = null,
    dropHighlighted: Boolean = false,
    focusTaskId: String?,
    returnModifier: Modifier,
    onSelect: (Task, Boolean) -> Unit = { _, _ -> },
    onDelete: (Task) -> Unit,
    onShowHistory: (Task) -> Unit,
) {
    var stepsExpanded by rememberSaveable(group.root.id) { mutableStateOf(!group.root.done) }
    val focusedGroup = group.root.id == plan.focusedId
    TaskCardFrame(focusedGroup, dropHighlighted) {
        val restoreChild = focusTaskId != null && focusTaskId != group.root.id && group.rows.any { it.id == focusTaskId }
        LaunchedEffect(restoreChild) {
            if (restoreChild) stepsExpanded = true
        }
        val rows = when {
            selected != null -> group.rows.filter { it in group.assigned }
            stepsExpanded || restoreChild -> group.rows
            else -> listOf(group.root)
        }
        val rowIds = rows.mapTo(hashSetOf(), Task::id)
        rows.forEach { task ->
            val canSelect = task in group.assigned
            val action = plan.actions(task).firstOrNull { it == TodayAction.Enqueue || it == TodayAction.Defer }
            val dragHandle = if (drag != null && action != null && selected == null) {
                Modifier.todayDragHandle(drag, task, action)
            } else Modifier
            val depth = tree.ancestorsOf(task).filter { it.id in rowIds }.take(MaxStepIndentation + 1).count()
            TaskSummary(
                task, plan.date, onOpen, onToggle, tree, plan, onTodayAction, onProgress,
                state.repeating[task.id], onRepeatAction, onShowHistory,
                onDelete = if (selected == null) { { onDelete(task) } } else null,
                indentation = depth,
                showParent = task.parentId !in rowIds,
                selection = selected?.let { if (canSelect) task.id in it else null },
                onSelect = { onSelect(task, it) },
                focusedGroup = focusedGroup,
                lastInGroup = rows.lastOrNull()?.id == task.id,
                modifier = if (task.id == focusTaskId) dragHandle.then(returnModifier) else dragHandle,
            )
        }
        if (group.root.done && group.rows.size > 1) {
            TextButton(onClick = { stepsExpanded = !stepsExpanded }) {
                Text(if (stepsExpanded) "收起 ${group.root.title}的步骤" else "展开 ${group.root.title}的步骤")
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

@Composable
internal fun TaskListPage(
    state: TodayUiState,
    onNew: () -> Unit,
    onOpen: (Task) -> Unit,
    onToggle: (Task, Boolean) -> Unit,
    onDelete: (List<TaskDeletionRequest>) -> Unit,
    onTodayAction: (Task, TodayAction) -> Unit,
    onProgress: (Task, Int) -> Unit,
    onRepeatAction: (Task, RepeatAction) -> Unit,
    management: TaskManagement,
    modifier: Modifier = Modifier,
    restoreTaskPath: List<String> = emptyList(),
    onFocusRestored: () -> Unit = {},
) {
    val tasks = state.tasks
    var query by rememberSaveable { mutableStateOf("") }
    var importance by rememberSaveable { mutableStateOf(ImportanceFilter.All) }
    var completion by rememberSaveable { mutableStateOf(CompletionFilter.All) }
    var type by rememberSaveable { mutableStateOf(TypeFilter.All) }
    var repeatHistoryTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    val managing = management.active
    val plan = state.plan
    val tree = plan.tree
    val visible = remember(state, query, importance, completion, type) {
        val search = query.trim()
        state.orderedTasks.filter { task ->
            task.title.contains(search, ignoreCase = true) &&
                (importance == ImportanceFilter.All || task.importance == importance.value) &&
                (type == TypeFilter.All || (task.id in state.repeating) == (type == TypeFilter.Repeat)) &&
                (completion == CompletionFilter.All || tree.root(task).done == (completion == CompletionFilter.Done))
        }
    }
    val visibleIds = remember(visible) { visible.mapTo(hashSetOf(), Task::id) }
    val taskRows = remember(visible, tree, visibleIds) { taskListRows(visible, visibleIds, tree) }
    val selectedIds = management.selected.filter { it in visibleIds }
    LaunchedEffect(visibleIds, state.loaded, state.loadFailed) {
        if (state.loaded && !state.loadFailed) management.selected = management.selected.filter { it in visibleIds }
    }
    val deletion = rememberTaskDeletion(tasks, management, onDelete)
    BackHandler(enabled = managing, onBack = management::clear)
    val list = rememberLazyListState()
    val returnFocus = remember { FocusRequester() }
    val returnView = remember { BringIntoViewRequester() }
    val returnModifier = Modifier.focusRequester(returnFocus).bringIntoViewRequester(returnView)
    val restoreId = restoreTaskPath.firstOrNull { it in visibleIds }
    val returnTarget = if (state.loaded && restoreTaskPath.isNotEmpty()) {
        if (restoreId == null) TaskFocusTarget("filters", 2) else TaskFocusTarget(
            restoreId, 3 + (if (managing) 1 else 0) + taskRows.indexOfFirst { it.task.id == restoreId }, restoreId,
        )
    } else null
    val activeCompletionFilter = completion != CompletionFilter.All
    val restoreFilterFocus = returnTarget?.key == "filters"
    RestoreListFocus(list, returnTarget, returnFocus, returnView, onFocusRestored)
    LazyColumn(
        state = list,
        modifier = modifier.fillMaxSize().imePadding(),
        contentPadding = pagePadding,
    ) {
        item {
            Column {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    PageHeading("所有任务")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = onNew, enabled = state.loaded && !state.loadFailed,
                            shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("添加任务")
                        }
                        if (managing || visible.isNotEmpty()) {
                            TextButton(onClick = { if (managing) management.clear() else management.active = true },
                                contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text(if (managing) "退出管理" else "管理")
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
            }
        }
        item {
            TaskSearch(query) { query = it }
        }
        item(key = "filters") {
            val columns = if (LocalDensity.current.fontScale > 1.35f) 1 else 3
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = columns) {
                Box(Modifier.weight(1f)) {
                    ChoiceMenu(type, TypeFilter.entries, { it.title },
                        modifier = Modifier.fillMaxWidth().then(if (restoreFilterFocus && !activeCompletionFilter) returnModifier else Modifier),
                        accessibilityLabel = "任务类型筛选", alignEnd = true) { type = it }
                }
                Box(Modifier.weight(1f)) {
                    ChoiceMenu(importance, ImportanceFilter.entries, { it.title }, Modifier.fillMaxWidth(),
                        accessibilityLabel = "重要性筛选", alignEnd = true) { importance = it }
                }
                Box(Modifier.weight(1f)) {
                    ChoiceMenu(completion, CompletionFilter.entries, { it.title },
                        modifier = Modifier.fillMaxWidth().then(if (restoreFilterFocus && activeCompletionFilter) returnModifier else Modifier),
                        accessibilityLabel = "完成状态筛选", alignEnd = true) { completion = it }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("任务", style = MaterialTheme.typography.labelMedium)
                Text("${visible.size} 项", style = MaterialTheme.typography.labelMedium)
            }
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
                EmptyPanel(when {
                    !state.loaded -> "正在读取任务"
                    state.loadFailed -> "无法读取本机任务"
                    tasks.isEmpty() -> "这里还没有任务记录"
                    else -> "没有匹配的任务"
                })
            }
        }
        itemsIndexed(taskRows, key = { _, row -> row.task.id }) { index, row ->
            val task = row.task
            val first = taskRows.getOrNull(index - 1)?.groupId != row.groupId
            val last = taskRows.getOrNull(index + 1)?.groupId != row.groupId
            Box(taskCardSegment(first, last)) {
                TaskSummary(
                    task, state.date, onOpen, onToggle,
                    tree, plan, onTodayAction, onProgress,
                    state.repeating[task.id], onRepeatAction, { repeatHistoryTaskId = it.id },
                    onDelete = if (managing) null else { { deletion.request(listOf(task.id)) } },
                    modifier = if (returnTarget?.taskId == task.id) returnModifier else Modifier,
                    indentation = row.indentation,
                    showParent = task.parentId !in visibleIds,
                    selection = if (managing) task.id in selectedIds else null,
                    onSelect = { checked ->
                        management.selected = if (checked) selectedIds + task.id else selectedIds - task.id
                    },
                    listRow = row,
                )
            }
        }
        item { Spacer(Modifier.height(72.dp)) }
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

@Composable
private fun TaskSearch(query: String, onQueryChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    val focus = LocalFocusManager.current
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp).heightIn(min = 48.dp)
            .background(colors.surface, shape).border(1.dp, colors.outlineVariant, shape)
            .padding(start = 10.dp, end = if (query.isEmpty()) 10.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
        DetailTextInput(
            "搜索任务", query, onQueryChange, Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        if (query.isNotEmpty()) {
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
private fun TodaySectionHeading(title: String, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 4.dp, height = 18.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
        SectionHeading(title)
    }
}

@Composable
private fun TodayDisclosure(
    title: String,
    count: Int,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    actionLabel: String = "",
    onClick: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { stateDescription = if (expanded) "已展开" else "已折叠" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TodaySectionHeading(title)
            Text("$count 项", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
            (if (expanded) "收起" else "展开") + actionLabel,
        )
    }
}

@Composable
internal fun EmptyPanel(title: String, action: String? = null, hint: String? = null, onAction: () -> Unit = {}) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier = Modifier.fillMaxWidth().drawBehind {
            val inset = 0.5.dp.toPx()
            drawRoundRect(
                outline, Offset(inset, inset), Size(size.width - inset * 2, size.height - inset * 2),
                CornerRadius(12.dp.toPx()),
                style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))),
            )
        }.padding(horizontal = 18.dp, vertical = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (action != null) {
            Icon(painterResource(R.drawable.ic_today_start), null, Modifier.size(26.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) {
            OutlinedButton(onClick = onAction, shape = RoundedCornerShape(8.dp)) {
                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(action)
            }
        }
    }
}

@Composable
private fun TaskCardFrame(focused: Boolean = false, highlighted: Boolean = false, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = if (focused) colors.primaryContainer else colors.surface),
        border = BorderStroke(1.dp, when {
            highlighted -> colors.primary
            focused -> focusOutline
            else -> colors.outlineVariant
        }),
    ) { content() }
}

// Keep each row in the lazy list while drawing one continuous outline for the visible branch.
@Composable
private fun taskCardSegment(first: Boolean, last: Boolean): Modifier {
    val colors = MaterialTheme.colorScheme
    val top = if (first) 12.dp else 0.dp
    val bottom = if (last) 12.dp else 0.dp
    val shape = RoundedCornerShape(top, top, bottom, bottom)
    return Modifier.fillMaxWidth().padding(top = if (first) 8.dp else 0.dp)
        .clip(shape).background(colors.surface).drawBehind {
            val stroke = 1.dp.toPx()
            val left = stroke / 2
            val right = size.width - left
            val topRadius = top.toPx()
            val bottomRadius = bottom.toPx()
            val border = Path().apply {
                moveTo(left, topRadius)
                if (first) {
                    quadraticTo(left, left, topRadius, left)
                    lineTo(right - topRadius, left)
                    quadraticTo(right, left, right, topRadius)
                } else {
                    moveTo(right, 0f)
                }
                lineTo(right, size.height - bottomRadius)
                if (last) {
                    quadraticTo(right, size.height - left, right - bottomRadius, size.height - left)
                    lineTo(bottomRadius, size.height - left)
                    quadraticTo(left, size.height - left, left, size.height - bottomRadius)
                } else {
                    moveTo(left, size.height)
                }
                lineTo(left, topRadius)
            }
            drawPath(border, colors.outlineVariant, style = Stroke(stroke))
        }
}

@Composable
private fun TaskSummary(
    task: Task,
    today: LocalDate,
    onOpen: (Task) -> Unit,
    onToggle: (Task, Boolean) -> Unit,
    tree: TaskTree,
    plan: TodayPlan,
    onTodayAction: (Task, TodayAction) -> Unit,
    onProgress: (Task, Int) -> Unit,
    repeat: RepeatStatus?,
    onRepeatAction: (Task, RepeatAction) -> Unit,
    onShowHistory: (Task) -> Unit,
    onDelete: (() -> Unit)?,
    indentation: Int,
    showParent: Boolean,
    modifier: Modifier = Modifier,
    selection: Boolean? = null,
    onSelect: (Boolean) -> Unit = {},
    focusedGroup: Boolean = false,
    lastInGroup: Boolean = false,
    listRow: TaskListRow? = null,
) {
    var confirmStop by key(today, repeat?.due) { rememberSaveable { mutableStateOf(false) } }
    val kind = if (task.parentId == null) "任务" else "步骤"
    val parentTitle = if (showParent || indentation > MaxStepIndentation) task.parentId?.let { tree[it]?.title } else null
    val locked = selection == null && (tree.hasCompletedAncestor(task) || repeat?.canAct == false)
    val staticRepeat = repeat?.takeIf { selection == null && (it.stopped || !it.canAct && !task.done) }
    val availability = staticRepeat?.let {
        when {
            it.stopped || it.skipped -> null
            it.due == null && it.nextDue != null -> "未到应做日"
            it.ended -> "重复已结束"
            plan.arrangement(task)?.deferred == true -> "已移到近期任务"
            task.parentId != null && it.due != today -> "往期仅可补勾顶层任务"
            task.parentId != null -> "加入待推进后可勾选"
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
    val depth = indentation.coerceAtMost(MaxStepIndentation)
    val branch = if (listRow != null || depth == 0) Modifier else Modifier.padding(start = (4 + (depth - 1) * 16).dp)
        .detailBranch(if (focusedGroup) focusOutline else colors.outlineVariant, last = lastInGroup).padding(start = 16.dp)
    val listBranch = if (listRow == null) Modifier else Modifier.taskListBranch(listRow, colors.outlineVariant)
        .padding(start = listRow.startPadding)
    Column(Modifier.fillMaxWidth().then(branch)) {
        Row(
            Modifier.fillMaxWidth().then(listBranch).padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (staticRepeat != null) {
                val marker = when {
                    staticRepeat.stopped -> "‖"
                    staticRepeat.skipped -> "–"
                    else -> "•"
                }
                Box(Modifier.size(TaskStatusTargetSize), contentAlignment = Alignment.Center) {
                    Text(
                        marker, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
            } else {
                val checked = selection ?: task.done
                val tint = if (locked) colors.onSurfaceVariant else colors.onPrimaryContainer
                Box(
                    Modifier.size(TaskStatusTargetSize).clip(RoundedCornerShape(8.dp)).toggleable(checked, enabled = !locked,
                        role = Role.Checkbox, onValueChange = { if (selection != null) onSelect(it) else onToggle(task, it) })
                        .semantics {
                            contentDescription = "$checkboxLabel ${task.title}"
                            if (locked) {
                                stateDescription = if (tree.hasCompletedAncestor(task)) "已完成，请先恢复上级" else "该轮已完成"
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(TaskStatusMarkSize).border(1.5.dp, tint, RoundedCornerShape(3.dp)),
                        contentAlignment = Alignment.Center) {
                        if (checked) Icon(Icons.Outlined.Check, null, Modifier.size(14.dp), tint = tint)
                    }
                }
            }
            Column(
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).then(modifier)
                    .clickable { if (selection != null) onSelect(!selection) else onOpen(task) }
                    .semantics { if (rowState != null) stateDescription = rowState }
                    .padding(vertical = if (depth == 0) 6.dp else 2.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        task.title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                        fontWeight = if (focusedGroup && depth == 0) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (repeat != null) {
                        Row(
                            Modifier.background(colors.onPrimaryContainer.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Refresh, null, Modifier.size(12.dp), tint = colors.onPrimaryContainer)
                            Text("重复", style = MaterialTheme.typography.labelSmall, color = colors.onPrimaryContainer)
                        }
                    }
                }
                if (parentTitle != null) {
                    Text("上级 $parentTitle", style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TaskDates(task, today)
                    if (repeat != null) RepeatDates(task, repeat, today, task.repeatSchedule?.rule?.displayLabel())
                    task.importance?.let {
                        val tint = it.labelColor()
                        Text(it.label(), modifier = Modifier.background(tint.copy(alpha = 0.1f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp), color = tint, style = MaterialTheme.typography.labelSmall)
                    }
                    plan.arrangement(task)?.let { arrangement ->
                        val scope = when {
                            arrangement.deferred && arrangement.scope == task.title -> "已暂移"
                            arrangement.deferred -> arrangement.scopeLabel()
                            arrangement.scope == task.title && repeat == null -> "今日"
                            arrangement.scope == task.title -> null
                            else -> arrangement.scope
                        } ?: return@let
                        Text(scope, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (onDelete != null) key(today, repeat?.due) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Outlined.MoreVert, "${task.title}的更多操作", Modifier.rotate(90f),
                            tint = colors.onSurfaceVariant)
                    }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("编辑$kind") },
                            onClick = { menu = false; onOpen(task) },
                        )
                        plan.actions(task).forEach { action ->
                            DropdownMenuItem(
                                text = { Text(action.label(task.id == plan.focusedId)) },
                                onClick = {
                                    menu = false
                                    onTodayAction(task, action)
                                },
                            )
                        }
                        if (repeat != null) {
                            if (!task.done && repeat.due == today && repeat.canAct) {
                                DropdownMenuItem(
                                    text = { Text("跳过今天") },
                                    onClick = { menu = false; onRepeatAction(task, RepeatAction.Skip) },
                                )
                            } else if (repeat.directlySkipped && !repeat.stopped) {
                                DropdownMenuItem(
                                    text = { Text("撤销跳过") },
                                    onClick = { menu = false; onRepeatAction(task, RepeatAction.UndoSkip) },
                                )
                            }
                            if (repeat.rootId == task.id) {
                                DropdownMenuItem(
                                    text = { Text("查看完成记录") },
                                    onClick = { menu = false; onShowHistory(task) },
                                )
                                DropdownMenuItem(
                                    text = { Text(if (repeat.stopped) "恢复重复" else "停止重复") },
                                    onClick = {
                                        menu = false
                                        if (repeat.stopped) onRepeatAction(task, RepeatAction.Resume) else confirmStop = true
                                    },
                                )
                            }
                        }
                        DropdownMenuItem(
                            text = { Text("删除$kind", color = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; onDelete() },
                        )
                    }
                }
            }
        }
        if (selection == null && task.parentId == null) {
            val hasSteps = tree.hasSteps(task)
            if (hasSteps || task.showProgress) {
                val progressBranch = if (listRow?.hasVisibleChildren == true) {
                    Modifier.taskListBranchBelowRoot(colors.outlineVariant)
                } else Modifier
                TaskProgressRow(task.title, tree.percent(task), progressBranch.padding(start = TaskStatusTargetSize, end = 12.dp, bottom = 8.dp)) {
                    if (repeat?.canAct != false && !hasSteps) {
                        key(today, repeat?.due) {
                            ProgressStageMenu(task.title, task.progress) { onProgress(task, it) }
                        }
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

@Composable
internal fun RepeatDates(task: Task, repeat: RepeatStatus, today: LocalDate, typeLabel: String? = "重复") {
    val overdue = repeat.due?.takeIf { it < today && !task.done && !repeat.skipped && !repeat.stopped }
    val completion = if (repeat.due == today) "今日已完成" else "本轮已完成"
    val status = when {
        repeat.stopped -> if (task.done) "已停止 · $completion" else "已停止"
        repeat.skipped -> if (repeat.due == today) "已跳过今天" else "本轮已跳过"
        task.done -> completion
        repeat.due == today -> "今天应做"
        else -> null
    }
    val nextDue = repeat.nextDue
    val ended = "重复已结束".takeIf { repeat.ended }
    val next = nextDue?.let { "下次 $it" } ?: ended
    if (typeLabel == null && overdue == null && status == null && next == null) return
    val colors = MaterialTheme.colorScheme
    Text(
        text = buildAnnotatedString {
            if (typeLabel != null) append(typeLabel)
            if (overdue != null) {
                if (length > 0) append(" · ")
                withStyle(SpanStyle(color = colors.error)) { append(overdue.toString()) }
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
                typeLabel,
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

internal fun TaskArrangement.scopeLabel(): String = if (deferred) "暂移范围 $scope" else "今日范围  $scope"

internal fun LocalDate.spokenDate(): String = format(spokenDateFormat)

@Composable
private fun TaskDates(task: Task, today: LocalDate) {
    val start = task.expectedStart ?: task.expectedEnd ?: return
    val end = task.expectedEnd ?: start
    val overdue = end < today
    val first = start.format(compactDateFormat)
    val displayedRange = if (start == end) first else "$first → ${end.format(compactDateFormat)}"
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

private fun TodayAction.label(focused: Boolean): String = when (this) {
    TodayAction.Enqueue -> "加入待推进"
    TodayAction.Defer -> "移到近期任务"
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
internal fun ProgressStageMenu(title: String, progress: Int, onChange: (Int) -> Unit) = ChoiceMenu(
    progress, progressLabels.indices.toList(), { progressLabels[it] },
    accessibilityLabel = progressName(title, "进度档位"), outlined = false, onChange = onChange,
)

@Composable
internal fun TaskProgressBar(title: String, percent: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    LinearProgressIndicator(
        progress = { percent / 100f },
        modifier = modifier.height(4.dp).drawBehind {
            val strokeWidth = 1.dp.toPx()
            val inset = strokeWidth / 2
            val inside = Size((size.width - strokeWidth).coerceAtLeast(0f), (size.height - strokeWidth).coerceAtLeast(0f))
            drawRoundRect(
                color = colors.outline,
                topLeft = Offset(inset, inset),
                size = inside,
                cornerRadius = CornerRadius(inside.height / 2),
                style = Stroke(strokeWidth),
            )
        }.taskProgressSemantics(title, percent),
        trackColor = colors.outline.copy(alpha = 0.28f),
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
            Text("$percent%", Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.labelMedium)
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
    onChange: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = label(value)
    val buttonSemantics = if (accessibilityLabel == null) Modifier else Modifier.semantics {
        contentDescription = accessibilityLabel
        stateDescription = currentLabel
    }
    val labelSemantics = if (accessibilityLabel == null) Modifier else Modifier.clearAndSetSemantics { }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = modifier.then(buttonSemantics),
            shape = RoundedCornerShape(6.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            border = if (outlined && indicatorColor == null) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
            colors = if (indicatorColor == null) ButtonDefaults.outlinedButtonColors()
                else ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
        ) {
            if (indicatorColor != null) {
                Box(Modifier.size(8.dp).background(indicatorColor, CircleShape))
                Spacer(Modifier.size(8.dp))
            }
            Text(currentLabel, modifier = Modifier.weight(1f, fill = alignEnd).then(labelSemantics),
                style = MaterialTheme.typography.labelMedium)
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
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
