package com.pace.app.feature.task.ui

import android.app.DatePickerDialog
import android.content.DialogInterface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pace.app.R
import com.pace.app.core.designsystem.DetailIcon
import com.pace.app.core.designsystem.DetailLine
import com.pace.app.core.designsystem.PaceTheme
import com.pace.app.core.designsystem.PageHeading
import com.pace.app.core.designsystem.controlShape
import com.pace.app.core.designsystem.focusOutline
import com.pace.app.core.designsystem.pagePadding
import com.pace.app.core.designsystem.panelShape
import com.pace.app.core.preferences.ThemeMode
import com.pace.app.feature.task.domain.Arrangement as TaskArrangement
import com.pace.app.feature.task.domain.DetailAction
import com.pace.app.feature.task.domain.DetailActionResult
import com.pace.app.feature.task.domain.Importance
import com.pace.app.feature.task.domain.MaxTaskTitleLength
import com.pace.app.feature.task.domain.Reminder
import com.pace.app.feature.task.domain.RepeatEvent
import com.pace.app.feature.task.domain.RepeatFrequency
import com.pace.app.feature.task.domain.RepeatRule
import com.pace.app.feature.task.domain.RepeatStatus
import com.pace.app.feature.task.domain.Task
import com.pace.app.feature.task.domain.TaskDeletionRequest
import com.pace.app.feature.task.domain.TaskEdit
import com.pace.app.feature.task.domain.TaskError
import com.pace.app.feature.task.domain.TaskReference
import com.pace.app.feature.task.domain.TaskResult
import com.pace.app.feature.task.domain.displayLabel
import com.pace.app.feature.task.domain.reminderShift
import com.pace.app.feature.task.domain.shiftBy
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.launch

@Composable
internal fun TaskDetailsPage(
    task: Task?,
    steps: List<Task>,
    onBack: () -> Unit,
    onOpenTask: (Task) -> Unit,
    onSave: suspend (TaskEdit) -> TaskResult,
    today: LocalDate,
    modifier: Modifier = Modifier,
    currentPercent: Int = 0,
    locked: Boolean = false,
    repeat: RepeatStatus? = null,
    automaticWeight: Int? = null,
    inheritedRule: RepeatRule? = null,
    history: List<RepeatEvent> = emptyList(),
    todayArrangement: TaskArrangement? = null,
    draftVersion: () -> Long = { task?.version ?: 0L },
    updateDraftVersion: (Long) -> Unit = {},
    captureDeletion: ((TaskReference) -> TaskDeletionRequest)? = null,
    onAction: (suspend (TaskReference, DetailAction, LocalDate?, List<TaskReference>?) -> DetailActionResult)? = null,
    formWrite: TaskFormWriteViewModel = viewModel(),
    now: LocalDateTime = LocalDateTime.now(),
    enqueueOnCreate: Boolean = false,
) {
    var baseFields by rememberSaveable(task?.id, stateSaver = TaskDetailFieldsSaver) { mutableStateOf(task.detailFields()) }
    var name by rememberSaveable(task?.id) { mutableStateOf(task?.title.orEmpty()) }
    var description by rememberSaveable(task?.id) { mutableStateOf(task?.description.orEmpty()) }
    var importance by rememberSaveable(task?.id) { mutableStateOf(task?.importance) }
    val defaultDate = today.takeIf { enqueueOnCreate }
    var start by rememberSaveable(task?.id) { mutableStateOf((task?.expectedStart ?: defaultDate)?.toString()) }
    var end by rememberSaveable(task?.id) { mutableStateOf((task?.expectedEnd ?: defaultDate)?.toString()) }
    var newSteps by rememberSaveable(task?.id) { mutableStateOf<List<String>>(arrayListOf()) }
    val canAddSteps = task?.parentId == null
    val stepDrafts = if (canAddSteps) newSteps else emptyList()
    var showProgress by rememberSaveable(task?.id) { mutableStateOf(task?.showProgress ?: false) }
    var progress by rememberSaveable(task?.id) { mutableIntStateOf(task?.progress ?: 0) }
    var weight by rememberSaveable(task?.id) {
        mutableStateOf(task?.weight?.let { BigDecimal.valueOf(it.toLong(), 2).toPlainString() }.orEmpty())
    }
    var reminders by rememberSaveable(task?.id) { mutableStateOf<List<Reminder>>(ArrayList(task?.reminders.orEmpty())) }
    var shiftEdit by remember { mutableStateOf<TaskEdit?>(null) }
    var convert by remember { mutableStateOf<(() -> Unit)?>(null) }
    val originalRule = task?.repeatSchedule?.rule
    var frequency by rememberSaveable(task?.id) { mutableStateOf(originalRule?.frequency) }
    var weekdays by rememberSaveable(task?.id) {
        mutableIntStateOf(originalRule?.weekdays.orEmpty().sumOf { 1 shl it.ordinal })
    }
    var repeatStart by rememberSaveable(task?.id) { mutableStateOf(originalRule?.start?.toString()) }
    var repeatEnd by rememberSaveable(task?.id) { mutableStateOf(originalRule?.end?.toString()) }
    var draftDue by rememberSaveable(task?.id) { mutableStateOf(repeat?.due?.toString()) }
    var savedProgress by rememberSaveable(task?.id) { mutableIntStateOf(task?.progress ?: 0) }
    val newTaskId = rememberSaveable { UUID.randomUUID().toString() }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var versionConflict by rememberSaveable { mutableStateOf(false) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var mergeNotice by rememberSaveable { mutableStateOf<String?>(null) }
    var nameError by rememberSaveable { mutableStateOf<String?>(null) }
    var invalidStepIndex by rememberSaveable { mutableIntStateOf(-1) }
    var dateError by rememberSaveable { mutableStateOf<String?>(null) }
    var weightError by rememberSaveable { mutableStateOf<String?>(null) }
    val nameField = remember { BringIntoViewRequester() }
    val invalidStepField = remember { BringIntoViewRequester() }
    val dateFields = remember { BringIntoViewRequester() }
    val weightField = remember { BringIntoViewRequester() }
    fun currentRule() = frequency?.let {
        RepeatRule(
            it,
            if (it == RepeatFrequency.Weekly) {
                DayOfWeek.entries.filterTo(linkedSetOf()) { day -> weekdays and (1 shl day.ordinal) != 0 }
            } else emptySet(),
            repeatStart?.let(LocalDate::parse).takeIf { _ -> it == RepeatFrequency.DateRange },
            repeatEnd?.let(LocalDate::parse).takeIf { _ -> it == RepeatFrequency.DateRange },
        )
    }
    val writeState = formWrite.state
    val saving = writeState != TaskFormWriteState.Ready
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var confirmStop by key(today, repeat?.due) { rememberSaveable { mutableStateOf(false) } }
    var deletion by rememberSaveable(stateSaver = TaskDeletionRequestsSaver) { mutableStateOf(emptyList<TaskDeletionRequest>()) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var nextFocus by remember { mutableStateOf<Int?>(null) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    BackHandler(enabled = saving) {}
    fun revealField(requester: BringIntoViewRequester) {
        scope.launch {
            withFrameNanos {}
            requester.bringIntoView()
        }
    }
    fun showDateError(message: String) {
        dateError = message
        revealField(dateFields)
    }
    fun showWeightError(message: String) {
        weightError = message
        revealField(weightField)
    }
    val requestNotification = rememberNotificationRequest()
    val finishedSave = writeState as? TaskFormWriteState.SaveFinished
    val awaitingSavedTask = finishedSave?.result == TaskResult.Saved && task != null &&
        finishedSave.edit.task?.let { task.version <= it.version } == true
    LaunchedEffect(finishedSave, awaitingSavedTask) {
        if (finishedSave == null || awaitingSavedTask) return@LaunchedEffect
        val result = finishedSave.result
        if (result is TaskResult.Failed) {
            when {
                result.error == TaskError.Changed && task != null -> {
                    versionConflict = true
                    error = "任务已有更新，请先核对最新版本"
                }
                result.error == TaskError.InvalidDates -> {
                    val message = if (finishedSave.edit.repeatRule?.frequency == RepeatFrequency.DateRange) {
                        "重复结束日期不能早于开始日期"
                    } else result.error.message()
                    showDateError(message)
                }
                result.error == TaskError.InvalidWeight && task?.parentId != null && finishedSave.edit.weight != task.weight ->
                    showWeightError(result.error.message())
                else -> error = result.error.message()
            }
        }
        formWrite.acknowledge(finishedSave)
        if (result == TaskResult.Saved) {
            if (!finishedSave.edit.reminders.isNullOrEmpty() && finishedSave.edit.reminders != baseFields.reminders) {
                requestNotification()
            }
            onBack()
        }
    }
    val finishedAction = writeState as? TaskFormWriteState.ActionFinished
    LaunchedEffect(finishedAction) {
        if (finishedAction == null) return@LaunchedEffect
        when (val result = finishedAction.result) {
            is DetailActionResult.Applied -> {
                updateDraftVersion(result.task.version)
                savedProgress = result.task.progress
                progress = result.task.progress
                draftDue = result.repeat?.due?.toString()
            }
            is DetailActionResult.Failed -> error = result.error.message()
            is DetailActionResult.Deleted -> return@LaunchedEffect
        }
        formWrite.acknowledge(finishedAction)
    }
    LaunchedEffect(task?.progress, repeat?.due) {
        if (progress == savedProgress) {
            savedProgress = task?.progress ?: 0
            progress = savedProgress
            draftDue = repeat?.due?.toString()
        }
    }
    val addStep = {
        nextFocus = newSteps.size
        newSteps = ArrayList(newSteps + "")
    }
    val title = when {
        task == null -> "新建任务"
        task.parentId == null -> "任务详情"
        else -> "步骤详情"
    }
    val kind = if (task?.parentId == null) "任务" else "步骤"
    val executeAction: (DetailAction, TaskDeletionRequest?) -> Unit = { action, removal ->
        if (onAction != null && task != null && !saving) {
            error = null
            focusManager.clearFocus()
            val reference = removal?.task ?: TaskReference(task.id, draftVersion())
            val due = repeat?.due
            formWrite.apply(action) {
                onAction(reference, action, due, removal?.descendants)
            }
        }
    }
    Column(modifier.fillMaxSize().imePadding()) {
        DetailHeader(title, onBack, backEnabled = !saving, compact = true) {
            if (task?.repeatSchedule != null && repeat != null && onAction != null) key(today, repeat.due) {
                var actionMenu by remember { mutableStateOf(false) }
                Box {
                    IconButton(enabled = !saving, onClick = { actionMenu = true }) {
                        Icon(Icons.Outlined.MoreVert, "${task.title}的更多操作")
                    }
                    DropdownMenu(expanded = actionMenu, onDismissRequest = { actionMenu = false }) {
                        DropdownMenuItem(text = { Text("查看完成记录") }, onClick = {
                            actionMenu = false
                            showHistory = true
                        })
                        DropdownMenuItem(text = { Text(if (repeat.stopped) "恢复重复" else "停止重复") }, onClick = {
                            actionMenu = false
                            if (repeat.stopped) executeAction(DetailAction.ResumeRepeat, null)
                            else confirmStop = true
                        })
                    }
                }
            }
        }
        val errorField = remember { BringIntoViewRequester() }
        LaunchedEffect(error, versionConflict) {
            if (error != null || versionConflict) errorField.bringIntoView()
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DetailGroup(accent = true) {
                val branchColor = focusOutline
                val nameBranch = if (canAddSteps || steps.isNotEmpty()) Modifier.detailParentBranch(branchColor) else Modifier
                DetailLine(nameBranch, icon = { DetailIcon(Icons.Outlined.Edit) }) {
                    DetailTextInput(
                        label = "${kind}名称",
                        value = name,
                        onValueChange = {
                            name = it
                            nameError = null
                        },
                        modifier = Modifier.weight(1f).bringIntoViewRequester(nameField),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        validation = nameError,
                    )
                }
                steps.forEachIndexed { index, step ->
                    key(step.id) {
                        val last = !canAddSteps && index == steps.lastIndex
                        Column(Modifier.detailBranch(branchColor, last).padding(start = 30.dp)) {
                            DetailLine(Modifier.clickable(enabled = !saving, role = Role.Button) { onOpenTask(step) }) {
                                Text(step.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                    color = if (step.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                                if (step.done) Icon(Icons.Outlined.Check, "已完成", Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary)
                                DetailIcon(Icons.AutoMirrored.Outlined.KeyboardArrowRight)
                            }
                        }
                    }
                }
                stepDrafts.forEachIndexed { index, step ->
                    val focusRequester = remember { FocusRequester() }
                    val invalid = index == invalidStepIndex
                    LaunchedEffect(nextFocus) {
                        if (nextFocus == index) {
                            focusRequester.requestFocus()
                            nextFocus = null
                            keyboard?.show()
                        }
                    }
                    DetailTextInput(
                        label = "步骤 ${steps.size + index + 1}",
                        value = step,
                        onValueChange = {
                            newSteps = ArrayList(newSteps).apply { this[index] = it }
                            if (invalid) invalidStepIndex = -1
                        },
                        modifier = Modifier.fillMaxWidth().detailBranch(branchColor).padding(start = 30.dp, top = 4.dp, bottom = 4.dp).focusRequester(focusRequester)
                            .then(if (invalid) Modifier.bringIntoViewRequester(invalidStepField) else Modifier),
                        validation = if (invalid) "步骤名称最多 $MaxTaskTitleLength 个字符" else null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = {
                            when {
                                index < newSteps.lastIndex -> nextFocus = index + 1
                                step.isNotBlank() -> addStep()
                                else -> focusManager.clearFocus()
                            }
                        }),
                    )
                }
                if (canAddSteps) {
                    DetailLine(
                        Modifier.detailBranch(branchColor, last = true).padding(start = 26.dp)
                            .clickable(enabled = !saving, role = Role.Button, onClick = addStep),
                    ) {
                        Icon(Icons.Outlined.Add, null, tint = MaterialTheme.colorScheme.primary)
                        Text("添加步骤", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            DetailGroup {
                DetailSelector("重要性", importance, listOf(null) + Importance.entries, { it.displayLabel() }, icon = {
                    Icon(painterResource(R.drawable.ic_task_flag), null, Modifier.height(18.dp),
                        tint = importance?.labelColor() ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }) { importance = it }
                HorizontalDivider(Modifier.padding(start = 28.dp))
                if (task?.parentId == null) {
                    AnimatedVisibility(frequency == null) {
                        Column {
                            DateRangeFields(
                                "预计", start, end, today, dateError, Modifier.bringIntoViewRequester(dateFields),
                                onStart = {
                                    start = it
                                    dateError = null
                                },
                                onEnd = {
                                    end = it
                                    dateError = null
                                },
                            )
                            HorizontalDivider(Modifier.padding(start = 28.dp))
                        }
                    }
                    DetailSelector("重复规则", frequency, listOf(null) + RepeatFrequency.entries, { it.label() },
                        icon = { DetailIcon(Icons.Outlined.Refresh) }) {
                        val change = { frequency = it; dateError = null }
                        if ((frequency == null) != (it == null) && reminders.isNotEmpty()) {
                            convert = { reminders = arrayListOf(); change() }
                        } else change()
                    }
                    Column(Modifier.fillMaxWidth().animateContentSize(tween(210))) {
                        when (frequency) {
                            null, RepeatFrequency.Daily -> Unit
                            RepeatFrequency.Weekly -> WeekdayPicker(weekdays) { weekdays = it }
                            RepeatFrequency.DateRange -> {
                                DateRangeFields(
                                    "重复", repeatStart, repeatEnd, today, dateError, Modifier.bringIntoViewRequester(dateFields),
                                    onStart = {
                                        repeatStart = it
                                        dateError = null
                                    },
                                    onEnd = {
                                        repeatEnd = it
                                        dateError = null
                                    },
                                )
                                val first = repeatStart?.let(LocalDate::parse)
                                val last = repeatEnd?.let(LocalDate::parse)
                                if (first != null && last != null && first <= last) {
                                    Text(
                                        "共 ${ChronoUnit.DAYS.between(first, last) + 1} 天，每天一次",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                    }
                    ReminderEditor(reminders, baseFields.reminders, now, frequency != null, currentRule(), start?.let(LocalDate::parse)) {
                        reminders = ArrayList(it)
                    }
                } else {
                    inheritedRule?.let { rule ->
                        Text("沿用上级任务的重复规则 · ${rule.displayLabel()}", style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlinedTextField(
                        value = weight,
                        onValueChange = {
                            weight = it
                            weightError = null
                        },
                        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(weightField),
                        label = { Text("步骤权重") },
                        isError = weightError != null,
                        supportingText = {
                            val hint = if (automaticWeight != null) "留空后分配 $automaticWeight%" else "留空分配平均权重"
                            Text(weightError ?: "0.01 至 0.99，$hint", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                    )
                }
                HorizontalDivider(Modifier.padding(start = 28.dp))
                DetailLine(icon = { DetailIcon(Icons.Outlined.Menu) }) {
                    DetailTextInput("说明", description, { description = it }, Modifier.weight(1f), singleLine = false)
                }
            }
            DetailGroup {
                todayArrangement?.let {
                    Text(it.scopeLabel(today), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (task != null && repeat != null) RepeatDates(task, repeat, today)
                if (steps.isNotEmpty() || stepDrafts.any(String::isNotBlank)) {
                    val percent = if (steps.isEmpty() && task?.done != true) 0 else currentPercent
                    DetailProgressSummary(name, percent)
                } else {
                    if (task?.parentId == null) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(value = showProgress, role = Role.Switch, onValueChange = { showProgress = it }),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("显示进度", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = showProgress, onCheckedChange = null)
                        }
                    }
                    AnimatedVisibility(showProgress || task?.parentId != null) {
                        if (!locked && repeat?.canAct != false && frequency == originalRule?.frequency) {
                            TaskProgressRow(name, progress * 25) {
                                key(repeat?.due) {
                                    ProgressStageMenu(name, progress) {
                                        savedProgress = task?.progress ?: 0
                                        draftDue = repeat?.due?.toString()
                                        progress = it
                                    }
                                }
                            }
                        } else {
                            DetailProgressSummary(name, currentPercent)
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().bringIntoViewRequester(errorField)) {
                error?.let { message ->
                    Text(
                        message,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (versionConflict) {
                    TextButton(onClick = { reviewing = true }) {
                        Text("核对最新版本")
                    }
                }
            }
            mergeNotice?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 5.dp) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (!keyboardOpen && task != null && onAction != null && captureDeletion != null) {
                    TextButton(enabled = !saving, onClick = {
                        deletion = listOf(captureDeletion(TaskReference(task.id, draftVersion())))
                        confirmDelete = true
                    }) { Text("删除$kind", color = MaterialTheme.colorScheme.error) }
                } else if (!keyboardOpen) {
                    TextButton(onClick = onBack, enabled = !saving) { Text("取消") }
                }
                if (!keyboardOpen && task != null && onAction != null && !locked && repeat?.canAct != false) {
                    TextButton(enabled = !saving, onClick = {
                        executeAction(if (task.done) DetailAction.Restore else DetailAction.Complete, null)
                    }) { Text(if (task.done) "恢复$kind" else "完成$kind") }
                }
                Button(modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = panelShape, enabled = !saving && !versionConflict, onClick = {
                    error = null
                    val titleLength = name.trim().length
                    nameError = when {
                        titleLength == 0 -> "请输入${kind}名称"
                        titleLength > MaxTaskTitleLength -> "${kind}名称最多 $MaxTaskTitleLength 个字符"
                        else -> null
                    }
                    if (nameError != null) {
                        invalidStepIndex = -1
                        focusManager.clearFocus()
                        revealField(nameField)
                        return@Button
                    }
                    invalidStepIndex = stepDrafts.indexOfFirst { it.trim().length > MaxTaskTitleLength }
                    if (invalidStepIndex != -1) {
                        focusManager.clearFocus()
                        revealField(invalidStepField)
                        return@Button
                    }
                    if (frequency == RepeatFrequency.DateRange && (repeatStart == null || repeatEnd == null)) {
                        focusManager.clearFocus()
                        showDateError("请选择重复开始和结束日期")
                        return@Button
                    }
                    val weightValue = parseStepWeight(weight)
                    if (task?.parentId != null && weight.isNotBlank() && weightValue == null) {
                        showWeightError("请输入 0.01 至 0.99，最多两位小数，或留空")
                        return@Button
                    }
                    mergeNotice = null
                    dateError = null
                    weightError = null
                    focusManager.clearFocus()
                    val rule = currentRule()
                    val edit = TaskEdit(
                        task = task?.let { TaskReference(it.id, draftVersion()) },
                        title = name,
                        description = description,
                        importance = importance,
                        expectedStart = start?.let(LocalDate::parse).takeIf { rule == null },
                        expectedEnd = end?.let(LocalDate::parse).takeIf { rule == null },
                        steps = stepDrafts.toList(),
                        newTaskId = newTaskId,
                        enqueueOnCreate = enqueueOnCreate,
                        showProgress = showProgress,
                        progress = progress.takeIf {
                            it != savedProgress && steps.isEmpty() && stepDrafts.none(String::isNotBlank) && rule == originalRule
                        },
                        weight = weightValue,
                        repeatRule = rule,
                        repeatDue = draftDue?.let(LocalDate::parse),
                        expectedRepeatProgress = savedProgress.takeIf { draftDue != null },
                        reminders = reminders.takeIf { it != baseFields.reminders }?.map { reminder ->
                            if (rule == null || rule == originalRule) reminder else reminder.copy(
                                overrides = reminder.overrides.filterKeys { it >= today && rule.matches(it) },
                            )
                        },
                    )
                    val delta = task?.let { reminderShift(it, edit.expectedStart, edit.expectedEnd) } ?: 0L
                    if (delta != 0L && rule == null && reminders.any {
                            it in baseFields.reminders && it.futureOnce(now)
                        }) shiftEdit = edit
                    else formWrite.save(edit, onSave)
                }) {
                    Icon(Icons.Outlined.Check, null, Modifier.size(18.dp))
                    Text("保存$kind", Modifier.padding(start = 6.dp), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    convert?.let { change ->
        AlertDialog(
            onDismissRequest = { convert = null },
            title = { Text("切换任务类型？") },
            text = { Text("切换后将清除原来的提醒设置，已到点的历史会保留。") },
            confirmButton = { TextButton(onClick = { change(); convert = null }) { Text("切换") } },
            dismissButton = { TextButton(onClick = { convert = null }) { Text("取消") } },
        )
    }
    shiftEdit?.let { edit ->
        val delta = reminderShift(requireNotNull(task), edit.expectedStart, edit.expectedEnd)
        val shifted = reminders.filter { it in baseFields.reminders && it.futureOnce(now) }
            .shiftBy(delta, now)
        ShiftReminderDialog(shifted, now, { shiftEdit = null }) { move ->
            shiftEdit = null
            val updated = reminders.map { item -> shifted.firstOrNull { it.id == item.id } ?: item }
            formWrite.save(if (move) edit.copy(reminders = updated) else edit, onSave)
        }
    }
    when (writeState) {
        TaskFormWriteState.Saving -> TaskWriteInProgress("正在保存")
        is TaskFormWriteState.SaveFinished -> if (awaitingSavedTask) TaskWriteInProgress("正在保存")
        is TaskFormWriteState.Applying -> TaskWriteInProgress(
            when (writeState.action) {
                DetailAction.Complete -> "正在完成"
                DetailAction.Restore -> "正在恢复"
                DetailAction.StopRepeat -> "正在停止重复"
                DetailAction.ResumeRepeat -> "正在恢复重复"
                DetailAction.Delete -> "正在删除"
            },
        )
        else -> Unit
    }
    if (reviewing && task != null) {
        val latest = task.detailFields()
        val schedule = when (frequency) {
            null -> TaskScheduleDraft(start = start, end = end)
            RepeatFrequency.Daily -> TaskScheduleDraft(RepeatFrequency.Daily)
            RepeatFrequency.Weekly -> TaskScheduleDraft(RepeatFrequency.Weekly, weekdays = weekdays)
            RepeatFrequency.DateRange -> TaskScheduleDraft(RepeatFrequency.DateRange, repeatStart, repeatEnd)
        }
        val needsProgressReview = progress != savedProgress &&
            (draftDue != repeat?.due?.toString() || steps.isNotEmpty() || locked || repeat?.canAct == false)
        val weightValue = parseStepWeight(weight)
        val draft = TaskDetailFields(name, description, importance, schedule, showProgress, weightValue,
            if (needsProgressReview) latest.progress else progress, reminders)
        val merge = mergeTaskDetail(baseFields.copy(progress = savedProgress), draft, latest)
        val applyMerge: (TaskDetailFields) -> Unit = { fields ->
            name = fields.name
            description = fields.description
            importance = fields.importance
            reminders = ArrayList(fields.reminders)
            frequency = fields.schedule.frequency
            when (frequency) {
                null -> {
                    start = fields.schedule.start
                    end = fields.schedule.end
                }
                RepeatFrequency.Daily -> Unit
                RepeatFrequency.Weekly -> weekdays = fields.schedule.weekdays
                RepeatFrequency.DateRange -> {
                    repeatStart = fields.schedule.start
                    repeatEnd = fields.schedule.end
                }
            }
            showProgress = fields.showProgress
            if (weight.isBlank() || weightValue != null) {
                weight = fields.weight?.let { BigDecimal.valueOf(it.toLong(), 2).toPlainString() }.orEmpty()
            }
            progress = fields.progress
            savedProgress = latest.progress
            draftDue = repeat?.due?.toString()
            baseFields = latest
            updateDraftVersion(task.version)
            reviewing = false
            versionConflict = false
            error = null
            nameError = null
            invalidStepIndex = -1
            dateError = null
            weightError = null
            mergeNotice = if (needsProgressReview) "已合并最新内容，请重新核对进度后保存。" else "已合并最新内容，请核对后保存。"
        }
        AlertDialog(
            onDismissRequest = { reviewing = false },
            title = { Text("核对任务更新") },
            text = {
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (merge.conflicts.isEmpty()) {
                        Text("可以合并两处编辑。合并后可继续检查和修改，再保存。")
                    } else {
                        Text("以下字段在两处都有修改。请选择这些字段保留哪一版，其余改动会合并。")
                        merge.conflicts.forEach {
                            Text(it.name, style = MaterialTheme.typography.labelLarge)
                            Text("已保存 · ${it.saved.ifBlank { "空白" }}")
                            Text("我的编辑 · ${it.draft.ifBlank { "空白" }}")
                        }
                    }
                    if (needsProgressReview) Text("进度条件已有更新，合并后请重新核对进度。")
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (merge.conflicts.isEmpty()) {
                        TextButton(onClick = { applyMerge(merge.keepDraft) }) { Text("合并最新内容") }
                    } else {
                        TextButton(onClick = { applyMerge(merge.keepDraft) }) { Text("保留我的编辑") }
                        TextButton(onClick = { applyMerge(merge.useSaved) }) { Text("采用已保存值") }
                    }
                    TextButton(onClick = { reviewing = false }) { Text("取消") }
                }
            },
        )
    }
    if (task != null && showHistory) RepeatHistoryDialog(task, history) { showHistory = false }
    if (task != null) {
        val confirmation = when {
            confirmDelete -> DetailAction.Delete
            confirmStop -> DetailAction.StopRepeat
            else -> null
        }
        confirmation?.let { action ->
            val deleting = action == DetailAction.Delete
            val removal = deletion.singleOrNull().takeIf { deleting }
            val label = if (deleting) "删除" else "停止"
            TaskConfirmationDialog(
                title = if (deleting) "删除$kind" else "停止重复",
                confirmLabel = label,
                onDismiss = {
                    confirmDelete = false
                    confirmStop = false
                    deletion = emptyList()
                },
                onConfirm = {
                    confirmDelete = false
                    confirmStop = false
                    deletion = emptyList()
                    executeAction(action, removal)
                },
                canConfirm = !deleting || removal != null,
            ) {
                if (deleting) {
                    val count = removal?.descendants?.size ?: 0
                    if (count > 0) item { Text("含 $count 个下级步骤") }
                    item { Text("关联安排和完成记录将一并删除。") }
                } else {
                    item { Text("停止后续重复安排。已有完成记录会保留。") }
                }
                item { Text(task.title) }
            }
        }
    }
}

private val stepWeightInput = Regex("""0?[.,]\d{1,2}""")

@Composable
internal fun TaskWriteInProgress(title: String) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        title = { Text(title) },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    )
}

@Composable
private fun DetailProgressSummary(title: String, percent: Int) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TaskProgressBar(title, percent, Modifier.weight(1f))
        Text("$percent%", Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun parseStepWeight(input: String): Int? {
    val value = input.trim()
    if (!stepWeightInput.matches(value)) return null
    return value.replace(',', '.').toBigDecimal().movePointRight(2).toInt().takeIf { it in 1..99 }
}

private fun RepeatFrequency?.label(): String = when (this) {
    null -> "不重复"
    RepeatFrequency.Daily -> "每天"
    RepeatFrequency.Weekly -> "每周"
    RepeatFrequency.DateRange -> "指定日期范围"
}

@Composable
private fun WeekdayPicker(weekdays: Int, onChange: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 48.dp * 7) 7 else 4
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns) {
            DayOfWeek.entries.forEach { day ->
                val mask = 1 shl day.ordinal
                val chosen = weekdays and mask != 0
                val colors = MaterialTheme.colorScheme
                val fill by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, tween(160))
                val textColor by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface, tween(160))
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp)
                        .toggleable(chosen, role = Role.Checkbox) { onChange(weekdays xor mask) }
                        .padding(3.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val label = "周${"一二三四五六日"[day.ordinal]}"
                    Text(
                        if (columns == 7) label.last().toString() else label,
                        Modifier.fillMaxWidth().background(fill, controlShape).padding(vertical = 8.dp)
                            .clearAndSetSemantics { text = AnnotatedString(label) },
                        style = MaterialTheme.typography.labelMedium, color = textColor, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun DateRangeFields(
    prefix: String,
    start: String?,
    end: String?,
    today: LocalDate,
    error: String?,
    modifier: Modifier,
    onStart: (String?) -> Unit,
    onEnd: (String?) -> Unit,
) {
    Column(modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 278.dp * LocalDensity.current.fontScale
            if (sideBySide) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ExpectedDateField("${prefix}开始", start, today, Modifier.weight(1f), onChange = onStart)
                    DetailIcon(Icons.AutoMirrored.Outlined.ArrowForward)
                    ExpectedDateField("${prefix}结束", end, today, Modifier.weight(1f), onChange = onEnd)
                }
            } else {
                Column {
                    ExpectedDateField("${prefix}开始", start, today, Modifier, showLabel = true, onChange = onStart)
                    HorizontalDivider(Modifier.padding(start = 28.dp))
                    ExpectedDateField("${prefix}结束", end, today, Modifier, showLabel = true, onChange = onEnd)
                }
            }
        }
        if (error != null) {
            Text(error, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun ExpectedDateField(
    label: String,
    value: String?,
    today: LocalDate,
    modifier: Modifier,
    showLabel: Boolean = false,
    onChange: (String?) -> Unit,
) {
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val confirmedDate = value?.let(LocalDate::parse)
    val onDateConfirmed by rememberUpdatedState(onChange)
    var pendingDate by rememberSaveable { mutableStateOf<String?>(null) }
    pendingDate?.let { selected ->
        DisposableEffect(context, dark) {
            val date = LocalDate.parse(selected)
            val theme = if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert
            val dialog = DatePickerDialog(
                context, theme,
                { _, year, month, day -> onDateConfirmed(LocalDate.of(year, month + 1, day).toString()) },
                date.year, date.monthValue - 1, date.dayOfMonth,
            )
            dialog.datePicker.setOnDateChangedListener { _, year, month, day ->
                pendingDate = LocalDate.of(year, month + 1, day).toString()
            }
            if (confirmedDate != null) {
                dialog.setButton(DialogInterface.BUTTON_NEUTRAL, "清空") { _, _ -> onDateConfirmed(null) }
            }
            dialog.setOnDismissListener { pendingDate = null }
            dialog.show()
            onDispose {
                dialog.setOnDismissListener(null)
                dialog.dismiss()
            }
        }
    }
    DetailLine(
        modifier.clickable(role = Role.Button) { pendingDate = (confirmedDate ?: today).toString() },
        icon = { DetailIcon(Icons.Outlined.DateRange) },
    ) {
        val displayDate = value?.replace('-', '/')
        val displayValue = when {
            displayDate == null -> label
            showLabel -> "$label  $displayDate"
            else -> displayDate
        }
        Text(
            displayValue,
            Modifier.weight(1f).clearAndSetSemantics {
                text = AnnotatedString(confirmedDate?.let { "$label ${it.spokenDate()}" } ?: label)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun MissingTaskPage(onBack: () -> Unit) {
    Column {
        DetailHeader("任务详情", onBack)
        Text("找不到该任务", Modifier.padding(pagePadding))
    }
}

@Composable
internal fun DetailHeader(
    title: String,
    onBack: () -> Unit,
    backEnabled: Boolean = true,
    compact: Boolean = false,
    actions: @Composable () -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, enabled = backEnabled) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
        }
        val titleModifier = Modifier.weight(1f).padding(end = 16.dp)
        if (compact) {
            Text(title, titleModifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
        } else {
            PageHeading(title, titleModifier)
        }
        actions()
    }
    HorizontalDivider()
}

@Preview(locale = "zh-rCN", widthDp = 360, showBackground = true)
@Composable
private fun TaskDetailsPreview() {
    PaceTheme(ThemeMode.Light) {
        TaskDetailsPage(
            Task("invoice", "整理报销发票"),
            listOf(Task("check", "核对付款凭证", "invoice")),
            {},
            {},
            { TaskResult.Saved },
            today = LocalDate.of(2026, 12, 3),
            formWrite = remember { TaskFormWriteViewModel() },
        )
    }
}
