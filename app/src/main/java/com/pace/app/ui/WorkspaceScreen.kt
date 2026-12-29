package com.pace.app.ui

import android.net.Uri
import com.pace.app.domain.reminderShift
import com.pace.app.domain.shiftBy
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pace.app.R
import com.pace.app.agent.AgentCoordinator
import com.pace.app.agent.AgentExecutionMode
import com.pace.app.data.Energy
import com.pace.app.data.ModelSettingsStore
import com.pace.app.data.ThemeMode
import com.pace.app.data.WorkbenchPreferences
import com.pace.app.domain.DetailAction
import com.pace.app.domain.DetailActionResult
import com.pace.app.domain.RepeatAction
import com.pace.app.domain.SkipTodayResult
import com.pace.app.domain.Task
import com.pace.app.domain.TaskDeletionRequest
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskReference
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TodayAction
import com.pace.app.domain.WorkspaceSnapshot
import com.pace.app.domain.WorkspaceView
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

private enum class MainPage(val route: String, val title: String, val icon: ImageVector) {
    Today("today", "今日任务", Icons.Outlined.DateRange),
    Tasks("tasks", "所有任务", Icons.AutoMirrored.Outlined.List),
    Settings("settings", "设置", Icons.Outlined.Settings),
}

private const val NewTask = "new-task/{pending}"
private const val TaskDetails = "task/{id}"
private const val TaskDraftVersion = "task-draft-version"

private class SkipUndoFeedback(
    override val message: String,
    val receipt: SkipFeedback.Skipped,
    val undo: () -> Unit,
) : SnackbarVisuals {
    override val actionLabel = "撤销"
    override val withDismissAction = false
    override val duration = SnackbarDuration.Indefinite
}

@Composable
private fun WorkspaceSnackbar(data: SnackbarData) {
    val feedback = data.visuals as? SkipUndoFeedback
    if (feedback == null) {
        Snackbar(data)
        return
    }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(data) {
        val baseTimeout = 10_000L
        val timeout = accessibility?.calculateRecommendedTimeoutMillis(
            baseTimeout, containsText = true, containsControls = true,
        ) ?: baseTimeout
        delay(checkNotNull(feedback.receipt.remainingTime(timeout)))
        data.dismiss()
    }
    Snackbar(action = {
        TextButton(
            onClick = feedback.undo,
            colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionContentColor),
        ) { Text(feedback.actionLabel) }
    }) { Text(feedback.message) }
}

@Composable
internal fun WorkspaceScreen(
    model: TodayViewModel,
    workbench: WorkbenchPreferences,
    agent: AgentCoordinator,
    modelSettings: ModelSettingsStore,
    deviceTimeChanges: StateFlow<Long>,
    notificationTarget: String?,
    consumeTarget: () -> Unit,
    onDarkChange: (Boolean) -> Unit,
) {
    val state by model.uiState.collectAsStateWithLifecycle()
    val theme by workbench.theme.collectAsStateWithLifecycle()
    val preference by workbench.preference.collectAsStateWithLifecycle()
    val agentExecutionMode by workbench.agentExecutionMode.collectAsStateWithLifecycle()
    val energy by workbench.energy.collectAsStateWithLifecycle()
    RefreshDeviceDate(model, deviceTimeChanges, state.upcoming.firstOrNull()?.at)
    PaceTheme(theme, onDarkChange) {
        WorkspaceContent(
            state, theme, preference, workbench::setTheme, workbench::savePreference,
            model::editTask, model::setCompleted, model::deleteTasks,
            energy?.value, workbench::reportEnergy, model::changeToday, model::setProgress, model::changeRepeat,
            agent, modelSettings, moveToToday = model::moveToToday, applyDetailAction = model::applyDetailAction,
            agentExecutionMode = agentExecutionMode, onAgentExecutionModeChange = workbench::setAgentExecutionMode,
            skipTodayActions = model.skipTodayActions,
            todayManagement = model.todayManagement, taskListManagement = model.taskListManagement,
            taskListWrites = model.taskListWrites, notificationTarget = notificationTarget, consumeTarget = consumeTarget,
        )
    }
}

@Composable
private fun WorkspaceContent(
    state: TodayUiState,
    theme: ThemeMode,
    preference: String = "",
    onThemeChange: (ThemeMode) -> Unit = {},
    onSavePreference: (String) -> Unit = {},
    editTask: suspend (TaskEdit) -> TaskResult = { TaskResult.Saved },
    setCompleted: suspend (TaskReference, Boolean, LocalDate?) -> TaskResult = { _, _, _ -> TaskResult.Saved },
    deleteTasks: (TaskManagement, List<TaskDeletionRequest>) -> Unit = { _, _ -> },
    energy: Energy? = null,
    onEnergyChange: (Energy?) -> Unit = {},
    changeToday: suspend (TaskReference, LocalDate, TodayAction) -> TaskResult = { _, _, _ -> TaskResult.Saved },
    setProgress: suspend (TaskReference, Int, LocalDate?) -> TaskResult = { _, _, _ -> TaskResult.Saved },
    changeRepeat: suspend (TaskReference, LocalDate, RepeatAction) -> TaskResult = { _, _, _ -> TaskResult.Saved },
    agent: AgentCoordinator? = null,
    modelSettings: ModelSettingsStore? = null,
    moveToToday: suspend (TaskReference, LocalDate, Boolean) -> TaskResult = { _, _, _ -> TaskResult.Saved },
    agentExecutionMode: AgentExecutionMode = AgentExecutionMode.ConfirmEachTime,
    onAgentExecutionModeChange: (AgentExecutionMode) -> Unit = {},
    applyDetailAction: (suspend (TaskReference, DetailAction, LocalDate, LocalDate?, List<TaskReference>?) -> DetailActionResult)? = null,
    skipTodayActions: SkipTodayActions? = null,
    todayManagement: TaskManagement = remember { TaskManagement() },
    taskListManagement: TaskManagement = remember { TaskManagement() },
    taskListWrites: TaskListWrites? = null,
    notificationTarget: String? = null,
    consumeTarget: () -> Unit = {},
) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val currentPage = MainPage.entries.find { it.route == entry?.destination?.route }
    val leaveTaskManagement: () -> Unit = {
        todayManagement.clear()
        taskListManagement.clear()
    }
    val taskPage = currentPage == MainPage.Today || currentPage == MainPage.Tasks
    val launcherVisible = taskPage && WindowInsets.ime.getBottom(LocalDensity.current) == 0
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var showModelSettings by rememberSaveable { mutableStateOf(false) }
    var restoreLauncher by rememberSaveable { mutableStateOf(false) }
    val launcherFocus = remember { FocusRequester() }
    var openedFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var openedTaskPath by rememberSaveable { mutableStateOf<List<String>>(arrayListOf()) }
    val restoreTask = openedTaskPath.takeIf { currentPage?.route == openedFrom && !sheetOpen }.orEmpty()
    val clearTaskFocus = {
        openedFrom = null
        openedTaskPath = arrayListOf()
    }
    var launcherX by rememberSaveable { mutableFloatStateOf(1f) }
    var launcherY by rememberSaveable { mutableFloatStateOf(1f) }
    fun pathToTask(id: String): List<String> = arrayListOf(id).apply {
        state.plan.tree[id]?.let { addAll(state.plan.tree.ancestorsOf(it).map(Task::id)) }
    }
    fun openNewTask(pending: Boolean) {
        leaveTaskManagement()
        nav.navigate("new-task/$pending")
    }
    val openTask: (Task) -> Unit = {
        leaveTaskManagement()
        if (taskPage) {
            openedFrom = currentPage.route
            openedTaskPath = pathToTask(it.id)
        }
        agent?.focusedTaskId = it.id
        nav.navigate("task/${Uri.encode(it.id)}")
    }
    LaunchedEffect(notificationTarget, state.loaded) {
        if (notificationTarget != null && state.loaded) {
            consumeTarget()
            state.plan.tree[notificationTarget]?.let {
                sheetOpen = false
                if (entry?.arguments?.getString("id") != it.id) openTask(it)
            }
        }
    }
    val back: () -> Unit = { nav.popBackStack() }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val todayList = rememberLazyListState()
    val taskList = rememberLazyListState()
    val settingsScroll = rememberScrollState()
    val focus = LocalFocusManager.current
    val writes = taskListWrites ?: remember(scope) { TaskListWrites(scope) }
    val skips = skipTodayActions ?: remember(scope) { SkipTodayActions(scope) { _, _, _ -> SkipTodayResult() } }
    val skipLocation = entry?.id?.let { SkipLocation(it, state.date) }
    LaunchedEffect(skipLocation) { skipLocation?.let(skips::updateLocation) }
    LaunchedEffect(state.date) { snackbar.currentSnackbarData?.dismiss() }
    LaunchedEffect(restoreLauncher, launcherVisible, sheetOpen) {
        if (restoreLauncher && launcherVisible && !sheetOpen) {
            withFrameNanos {}
            launcherFocus.requestFocus()
            restoreLauncher = false
        }
    }
    writes.failures.forEach { receipt ->
        key(receipt) {
            LaunchedEffect(receipt) {
                snackbar.showSnackbar(receipt.error.message())
                writes.acknowledge(receipt)
            }
        }
    }
    val taskAction: (Task, TodayAction) -> Unit = { task, action ->
        writes.submit { changeToday(task.reference, state.date, action) }
    }
    var moveTarget by remember(state.date) { mutableStateOf<Task?>(null) }
    fun moveTaskToToday(task: Task) {
        if (task.reminders.any { it.futureOnce(state.workspace.now) }) moveTarget = task
        else writes.submit { moveToToday(task.reference, state.date, false) }
    }
    moveTarget?.let { task ->
        val now = state.workspace.now
        val shifted = task.reminders.filter { it.futureOnce(now) }
            .shiftBy(reminderShift(task, state.date, null), now)
        ShiftReminderDialog(shifted, now, { moveTarget = null }) { move ->
            moveTarget = null
            writes.submit { moveToToday(task.reference, state.date, move) }
        }
    }
    fun changeProgress(task: Task, progress: Int) {
        writes.submit {
            setProgress(task.reference, progress, state.repeating[task.id]?.due)
        }
    }
    fun toggleTask(task: Task, done: Boolean) {
        writes.submit {
            setCompleted(task.reference, done, state.repeating[task.id]?.due)
        }
    }
    val deletionOwner = when (currentPage) {
        MainPage.Today -> todayManagement
        MainPage.Tasks -> taskListManagement
        else -> null
    }
    val deletionErrors = deletionOwner?.deletionErrors.orEmpty()
    LaunchedEffect(deletionOwner, deletionErrors) {
        if (deletionOwner != null && deletionErrors.isNotEmpty()) {
            val reasons = deletionErrors.distinct().joinToString("。") { it.message() }
            val message = if (deletionErrors.size == 1) reasons else "${deletionErrors.size} 项删除失败。$reasons"
            snackbar.showSnackbar(message)
            if (deletionOwner.deletionErrors == deletionErrors) deletionOwner.clearDeletionErrors()
        }
    }
    val requestSkip: (List<TaskReference>) -> Unit = { tasks ->
        if (skipLocation != null) skips.skip(skipLocation, tasks)
    }
    skips.feedback.forEach { receipt ->
        key(receipt) {
            LaunchedEffect(receipt, skipLocation) {
                if (receipt.location != skipLocation) return@LaunchedEffect
                when (receipt) {
                    is SkipFeedback.Skipped -> {
                        val result = receipt.result
                        val reasons = result.errors.distinct().joinToString("。") { it.message() }
                        if (result.applied.isEmpty()) {
                            if (reasons.isNotEmpty()) snackbar.showSnackbar(reasons)
                        } else if (receipt.remainingTime() != 0L) {
                            val message = "已跳过今天的 ${result.removedArrangements} 项安排"
                            val text = if (reasons.isEmpty()) message else "$message。${result.errors.size} 项未能跳过。$reasons"
                            val feedback = SkipUndoFeedback(text, receipt) { skips.undo(receipt) }
                            snackbar.showSnackbar(feedback)
                        }
                    }
                    is SkipFeedback.UndoFailed -> {
                        snackbar.showSnackbar("${receipt.failures} 项跳过操作未能撤销，请检查当前轮次")
                    }
                }
                skips.acknowledge(receipt)
            }
        }
    }
    val repeatAction: (Task, RepeatAction) -> Unit = { task, action ->
        if (action == RepeatAction.Skip) {
            requestSkip(listOf(task.reference))
        } else {
            writes.submit { changeRepeat(task.reference, state.date, action) }
        }
    }

    Scaffold(snackbarHost = {
        SnackbarHost(snackbar) { data -> WorkspaceSnackbar(data) }
    }, bottomBar = {
        if (currentPage != null) {
            WorkspaceNavigation(currentPage, reserveLauncher = launcherVisible && launcherY == 1f) { page ->
                if (currentPage == page) {
                    focus.clearFocus()
                    scope.launch {
                        when (page) {
                            MainPage.Today -> todayList.animateScrollToItem(0)
                            MainPage.Tasks -> taskList.animateScrollToItem(0)
                            MainPage.Settings -> settingsScroll.animateScrollTo(0)
                        }
                    }
                } else {
                    leaveTaskManagement()
                    snackbar.currentSnackbarData?.dismiss()
                    nav.navigate(page.route) {
                        popUpTo(MainPage.Today.route) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            }
        }
    }) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
                NavHost(
                    navController = nav,
                    startDestination = MainPage.Today.route,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        if (targetState.destination.route in listOf(NewTask, TaskDetails)) {
                            slideInHorizontally(tween(260)) { it / 5 } + fadeIn(tween(180))
                        } else {
                            slideInVertically(tween(210)) { it / 50 } + fadeIn(tween(160))
                        }
                    },
                    exitTransition = { fadeOut(tween(100)) },
                    popEnterTransition = { fadeIn(tween(190)) },
                    popExitTransition = {
                        if (initialState.destination.route in listOf(NewTask, TaskDetails)) {
                            slideOutHorizontally(tween(210)) { it / 5 } + fadeOut(tween(150))
                        } else fadeOut(tween(100))
                    },
                ) {
                    composable(MainPage.Today.route) {
                        TodayPage(
                            state, energy, onEnergyChange, ::openNewTask, openTask,
                            { task, done -> toggleTask(task, done) }, { deleteTasks(todayManagement, it) }, taskAction, ::moveTaskToToday,
                            { task, progress -> changeProgress(task, progress) }, repeatAction, requestSkip,
                            todayManagement, list = todayList,
                            restoreTaskPath = restoreTask.takeIf { currentPage == MainPage.Today }.orEmpty(),
                            onFocusRestored = clearTaskFocus,
                        )
                    }
                    composable(MainPage.Tasks.route) {
                        TaskListPage(
                            state, { openNewTask(pending = false) }, openTask, ::toggleTask, { deleteTasks(taskListManagement, it) }, taskAction, ::moveTaskToToday,
                            ::changeProgress, repeatAction, taskListManagement, list = taskList,
                            modifier = Modifier.consumeWindowInsets(padding),
                            restoreTaskPath = restoreTask.takeIf { currentPage == MainPage.Tasks }.orEmpty(),
                            onFocusRestored = clearTaskFocus,
                        )
                    }
                    composable(MainPage.Settings.route) {
                        SettingsPage(
                            theme, preference, onThemeChange, onSavePreference,
                            agentExecutionMode, onAgentExecutionModeChange, scroll = settingsScroll,
                            modifier = Modifier.consumeWindowInsets(padding),
                        ) {
                            showModelSettings = true
                        }
                    }
                    composable(NewTask, arguments = listOf(navArgument("pending") { type = NavType.BoolType })) { destination ->
                        val returnFromNewTask: () -> Unit = {
                            if (nav.currentBackStackEntry == destination) back()
                        }
                        TaskDetailsPage(
                            null, emptyList(), returnFromNewTask, openTask, editTask, today = state.date, now = state.workspace.now,
                            enqueueOnCreate = destination.arguments!!.getBoolean("pending"),
                            modifier = Modifier.consumeWindowInsets(padding),
                        )
                    }
                    composable(TaskDetails, arguments = listOf(navArgument("id") { type = NavType.StringType })) { destination ->
                        val id = destination.arguments?.getString("id")
                        val formWrite: TaskFormWriteViewModel = viewModel()
                        val writeState = formWrite.state
                        val actionResult = (writeState as? TaskFormWriteState.ActionFinished)?.result
                        val deleted = actionResult as? DetailActionResult.Deleted
                        val deleting = (writeState as? TaskFormWriteState.Applying)?.action == DetailAction.Delete
                        val tree = state.plan.tree
                        val task = id?.let { tree[it] }
                        val returnFromDetails: () -> Unit = {
                            if (nav.currentBackStackEntry == destination) back()
                        }
                        LaunchedEffect(deleted, task?.id) {
                            if (deleted == null || task != null || nav.currentBackStackEntry != destination) return@LaunchedEffect
                            val previous = nav.previousBackStackEntry
                            deleted.parentRevision?.let { revision ->
                                if (previous?.arguments?.getString("id") == revision.before.id) {
                                    val parentDraft = previous.savedStateHandle
                                    if (parentDraft.get<Long>(TaskDraftVersion) == revision.before.version) {
                                        parentDraft[TaskDraftVersion] = revision.after.version
                                    }
                                }
                            }
                            returnFromDetails()
                        }
                        if (deleted != null || (task == null && deleting)) {
                            DetailHeader("任务详情", returnFromDetails, backEnabled = false)
                            TaskWriteInProgress("正在删除")
                        } else if (!state.loaded) {
                            DetailHeader("任务详情", returnFromDetails)
                        } else if (task == null) {
                            MissingTaskPage(returnFromDetails)
                        } else {
                            val draft = destination.savedStateHandle
                            LaunchedEffect(destination) {
                                if (!draft.contains(TaskDraftVersion)) draft[TaskDraftVersion] = task.version
                            }
                            TaskDetailsPage(
                                task, tree.directSteps(task), returnFromDetails, openTask, editTask, state.date, now = state.workspace.now,
                                modifier = Modifier.consumeWindowInsets(padding),
                                currentPercent = tree.percent(task),
                                locked = tree.hasCompletedAncestor(task),
                                repeat = state.repeating[task.id],
                                automaticWeight = tree.automaticWeight(task),
                                inheritedRule = task.parentId?.let { tree.root(task).repeatSchedule?.rule },
                                history = state.repeatHistory[task.id].orEmpty(),
                                todayArrangement = state.plan.arrangement(task),
                                draftVersion = { draft[TaskDraftVersion] ?: task.version },
                                updateDraftVersion = { version -> draft[TaskDraftVersion] = version },
                                captureDeletion = tree::deletionRequest,
                                onAction = applyDetailAction?.let { apply ->
                                    { reference, action, due, expectedDescendants ->
                                        apply(reference, action, state.date, due, expectedDescendants)
                                    }
                                },
                                formWrite = formWrite,
                            )
                        }
                    }
                }
            }
        }
    }

    if (launcherVisible) {
        Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.TopCenter) {
            AgentLauncher(launcherX, launcherY, { x, y ->
                launcherX = x
                launcherY = y
            }, Modifier.widthIn(max = 560.dp).focusRequester(launcherFocus)) { sheetOpen = true }
        }
    }
    if (taskPage && sheetOpen && agent != null) {
        AgentSheet(
            agent = agent,
            zone = state.zone,
            onClose = {
                sheetOpen = false
                restoreLauncher = true
            },
            onModelSettings = {
                leaveTaskManagement()
                showModelSettings = true
            },
        )
    }
    if (showModelSettings && modelSettings != null) {
        ModelSettingsPage(modelSettings) { showModelSettings = false }
    }
}

@Composable
private fun WorkspaceNavigation(selectedPage: MainPage, reserveLauncher: Boolean, onSelect: (MainPage) -> Unit) {
    val endInset by animateDpAsState(if (reserveLauncher) 68.dp else 8.dp, tween(200))
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().background(colors.surface).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HorizontalDivider()
        BoxWithConstraints(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = 8.dp, top = 6.dp, end = endInset, bottom = 6.dp)) {
            val tabWidth = maxWidth / MainPage.entries.size
            val indicatorX by animateDpAsState(
                tabWidth * selectedPage.ordinal, spring(dampingRatio = 0.86f, stiffness = 520f),
            )
            Box(
                Modifier.offset { IntOffset(indicatorX.roundToPx(), 0) }.width(tabWidth),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(Modifier.size(60.dp, 30.dp).background(colors.primaryContainer, CircleShape))
            }
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                MainPage.entries.forEach { page ->
                    val selected = page == selectedPage
                    val scale by animateFloatAsState(if (selected) 1.08f else 0.94f,
                        spring(dampingRatio = 0.52f, stiffness = 420f))
                    val tint by animateColorAsState(if (selected) colors.primary else colors.onSurfaceVariant, tween(160))
                    Column(
                        Modifier.weight(1f).heightIn(min = 52.dp).clip(controlShape)
                            .selectable(selected, role = Role.Tab) { onSelect(page) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Box(Modifier.height(30.dp), contentAlignment = Alignment.Center) {
                            Icon(page.icon, null, Modifier.size(22.dp).graphicsLayer { scaleX = scale; scaleY = scale }, tint = tint)
                        }
                        Text(page.title, style = MaterialTheme.typography.labelMedium, color = tint,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
    }
}

internal val pagePadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp)

@Composable
private fun AgentLauncher(
    x: Float,
    y: Float,
    onMove: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 9.dp)) {
        val density = LocalDensity.current
        val width = with(density) { (maxWidth - 48.dp).toPx().coerceAtLeast(0f) }
        val height = with(density) { (maxHeight - 48.dp).toPx().coerceAtLeast(0f) }
        val bar = with(density) { 68.dp.toPx() }
        val target = Offset(x * width, if (y == 1f) height else (y * height).coerceAtMost((height - bar).coerceAtLeast(0f)))
        var dragging by remember(width, height) { mutableStateOf<Offset?>(null) }
        val resting by animateOffsetAsState(
            dragging ?: target, if (dragging != null) snap() else spring(dampingRatio = 0.85f, stiffness = 520f),
        )
        val move by rememberUpdatedState(onMove)
        FloatingActionButton(
            onClick = onClick,
            modifier = Modifier.size(48.dp)
                .offset {
                    val point = dragging ?: resting
                    IntOffset(point.x.roundToInt(), point.y.roundToInt())
                }
                .pointerInput(width, height) {
                    detectDragGestures(
                        onDragStart = { dragging = resting },
                        onDragCancel = { dragging = null },
                        onDragEnd = {
                            val point = dragging ?: return@detectDragGestures
                            // Release near the navigation bar to dock, otherwise leave all tabs free.
                            if (point.y >= height - bar / 2) move(1f, 1f)
                            else move(point.x / width.coerceAtLeast(1f), point.y / height.coerceAtLeast(1f))
                            dragging = null
                        },
                    ) { change, amount ->
                        change.consume()
                        val point = (dragging ?: resting) + amount
                        dragging = Offset(point.x.coerceIn(0f, width), point.y.coerceIn(0f, height))
                    }
                },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = if (y == 1f && dragging == null) 0.dp else 3.dp),
            shape = CircleShape,
        ) {
            Icon(painterResource(R.drawable.ic_agent), contentDescription = "打开 Agent 对话")
        }
    }
}

internal fun TaskError.message(): String = when (this) {
    TaskError.Missing -> "找不到该任务"
    TaskError.Changed -> "任务已更新，请返回后重新打开"
    TaskError.TitleRequired -> "请输入名称"
    TaskError.TitleTooLong -> "任务或步骤名称最多 200 个字符"
    TaskError.InvalidReminder -> "请检查提醒时间，不能重复或设置在过去"
    TaskError.InvalidDates -> "预计结束日期不能早于开始日期"
    TaskError.ParentCompleted -> "请先恢复已完成的上级"
    TaskError.TooManySteps -> "直接步骤最多 99 个"
    TaskError.StepNestingUnavailable -> "请在顶层任务下添加步骤"
    TaskError.DateChanged -> "本地日期已更改，请刷新后重试"
    TaskError.ArrangementUnavailable -> "当前任务无法执行该安排操作"
    TaskError.ArrangementSourceMissing -> "原安排已不存在"
    TaskError.InvalidProgress -> "请先确认步骤和进度的设置"
    TaskError.InvalidWeight -> "同组步骤的总权重最多 0.99，每个平均步骤至少分配 0.01"
    TaskError.RepeatWeekdaysRequired -> "每周重复至少选择一天"
    TaskError.RepeatUnavailable -> "当前轮次已变化，或这项任务无法执行该操作"
    TaskError.Storage -> "本机保存失败，请重试"
}

@Composable
private fun RefreshDeviceDate(model: TodayViewModel, deviceTimeChanges: StateFlow<Long>, next: java.time.LocalDateTime?) {
    val timeChange by deviceTimeChanges.collectAsStateWithLifecycle()
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(model) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    LaunchedEffect(model, resumed, timeChange, next) {
        if (resumed) {
            while (true) {
                delay(model.refreshDate())
            }
        }
    }
}

@Preview(locale = "zh-rCN", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
private fun EmptyWorkspacePreview() {
    PaceTheme(ThemeMode.Light) {
        WorkspaceContent(TodayUiState(WorkspaceView(WorkspaceSnapshot(), LocalDate.of(2026, 12, 3)), ZoneId.of("Asia/Shanghai")), ThemeMode.Light)
    }
}

@Preview(locale = "zh-rCN", widthDp = 320, heightDp = 640, fontScale = 1.5f, showBackground = true)
@Composable
private fun SampleWorkspacePreview() {
    val date = LocalDate.of(2026, 12, 3)
    val tasks = listOf(
        Task("invoice", "整理报销发票", expectedEnd = date),
        Task("notes", "更新项目笔记", expectedStart = date.minusDays(1), expectedEnd = date.plusDays(1)),
    )
    PaceTheme(ThemeMode.Dark) {
        WorkspaceContent(TodayUiState(WorkspaceView(WorkspaceSnapshot(tasks = tasks), date), ZoneId.of("Asia/Shanghai")), ThemeMode.Dark)
    }
}
