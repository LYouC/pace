package com.pace.app.feature.diary

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pace.app.core.designsystem.Landscape
import com.pace.app.core.designsystem.LocalDarkTheme
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest

@Composable
internal fun DiaryScreen(model: DiaryViewModel, timeChanges: StateFlow<Long>, exit: () -> Unit) {
    val today by produceState(model.calendar.today()) {
        timeChanges.collectLatest {
            while (true) {
                val current = model.calendar.currentDay()
                value = current.date
                delay(current.millisUntilNextDay)
            }
        }
    }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val index by produceState<DiaryIndex?>(null, retry) {
        failed = false
        model.index.catch { failed = true }.collect { value = it }
    }
    val home = rememberLazyListState()
    val selected = model.selected
    val month = remember(selected) { LazyListState() }
    val current = model.page
    var dialog by remember(current) { mutableStateOf<DiaryDialog?>(null) }
    val back = {
        if (!model.busy) when (current) {
            DiaryPage.Home -> exit()
            DiaryPage.Month -> model.home()
            DiaryPage.Year, is DiaryPage.Read -> model.toList()
            is DiaryPage.Write -> if (current.changed) dialog = DiaryDialog.Leave else model.discard(current)
        }
    }
    BackHandler { back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            if (failed) TextButton(onClick = { retry++ }) { Text("读取失败，点此重试") }
            model.error?.let { Text(it, Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.error) }
            AnimatedContent(current, transitionSpec = {
                val direction = if (targetState.depth > initialState.depth) 1 else -1
                (fadeIn(tween(210)) + slideInHorizontally(tween(260)) { it / 9 * direction }) togetherWith
                    (fadeOut(tween(130)) + slideOutHorizontally(tween(190)) { -it / 16 * direction })
            }, label = "日记页面") { page ->
                val data = index
                when (page) {
                    DiaryPage.Home -> HomePage(model, data, today, home, back)
                    DiaryPage.Month -> if (selected != null) {
                        MonthPage(model, data?.days.orEmpty(), selected, today, month, back)
                    }
                    DiaryPage.Year -> YearPage(model, data?.days.orEmpty().keys, today, back)
                    is DiaryPage.Read -> ReadingPage(page.entry, back,
                        edit = { model.write(page.entry.day, page.entry.id, page) },
                        delete = { if (model.page === page) dialog = DiaryDialog.Delete })
                    is DiaryPage.Write -> WritingPage(page, model, back)
                }
            }
        }
    }
    when (dialog) {
        DiaryDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("删除这篇日记？") },
            text = { Text("正文和这篇日记的草稿将一起删除，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    if (current is DiaryPage.Read) model.delete(current)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("取消") } },
        )
        DiaryDialog.Leave -> {
            val editor = current as DiaryPage.Write
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("离开前要保存吗？") },
                confirmButton = {
                    TextButton(onClick = { dialog = null; model.save(editor) }, enabled = !editor.value.empty) {
                        Text(if (editor.value.body.isBlank()) "保留草稿" else "保存")
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { dialog = null; model.discard(editor) }) {
                            Text("放弃", color = MaterialTheme.colorScheme.error)
                        }
                        TextButton(onClick = { dialog = null }) { Text("继续写") }
                    }
                },
            )
        }
        null -> Unit
    }
}

private enum class DiaryDialog { Leave, Delete }

@Composable
internal fun BackButton(onBack: () -> Unit) {
    IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
}

@Composable
internal fun WriteButton(label: String, onWrite: () -> Unit) {
    IconButton(onWrite) { Icon(Icons.Outlined.Edit, label) }
}

@Composable
private fun HomePage(
    model: DiaryViewModel, index: DiaryIndex?, today: LocalDate, state: LazyListState, back: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        item("heading") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.offset(x = (-10).dp)) { BackButton(back) }
                Box(Modifier.offset(x = 10.dp)) { WriteButton("写日记") { model.write(today) } }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val space = if (maxWidth >= 320.dp && LocalDensity.current.fontScale < 1.3f) maxWidth * 0.35f else 0.dp
                if (space > 0.dp) {
                    Landscape(Modifier.align(Alignment.CenterEnd).width(space + 8.dp).height(100.dp).clipToBounds().drawWithContent {
                        drawContent()
                        val clear = colors.background.copy(alpha = 0f)
                        drawRect(Brush.horizontalGradient(0f to colors.background, 0.42f to clear, 0.94f to clear, 1f to colors.background))
                        drawRect(Brush.verticalGradient(0f to colors.background, 0.3f to clear, 0.72f to clear, 1f to colors.background))
                    }, LocalDarkTheme.current)
                }
                Column(Modifier.padding(start = 3.dp, end = space)) {
                    Row(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "打开月历") {
                        model.month(today)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Text(today.monthDay, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(today.weekday, Modifier.padding(start = 12.dp), fontSize = 15.sp)
                    }
                    AnimatedContent(today.greeting(index?.greeting), label = "今日问候") {
                        Text(it, fontSize = 15.sp, lineHeight = 24.sp)
                    }
                    TextButton(onClick = { model.refresh(today) }, enabled = !model.refreshing, contentPadding = PaddingValues(0.dp)) {
                        if (model.refreshing) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("换一句", fontSize = 14.sp)
                    }
                    model.greetingError?.let { Text(it, color = colors.onSurfaceVariant, fontSize = 13.sp) }
                }
            }
        }
        val drafts = (model.recovery + index?.drafts.orEmpty()).toList()
        items(drafts, key = { "draft-${it.day}-${it.entryId}" }) { draft ->
            TextButton(onClick = { model.write(draft.day, draft.entryId) }) {
                val warning = if (draft in model.recovery) "暂存失败，仅在内存中\n" else ""
                Text(warning + "继续写 · ${draft.day.fullDate}" + if (draft.entryId == 0L) "" else " · 修改稿")
            }
        }
        if (index == null) return@LazyColumn
        if (index.entries.isEmpty() && drafts.isEmpty()) {
            item { Text("点右上角的笔，写下第一句。", Modifier.padding(vertical = 40.dp), color = colors.onSurfaceVariant) }
        }
        var previousMonth: YearMonth? = null
        for ((day, records) in index.days) {
            val month = YearMonth.from(day)
            if (month != previousMonth) {
                item("month-$month") {
                    Text(month.heading, Modifier.fillMaxWidth().padding(top = 12.dp),
                        textAlign = TextAlign.Center, fontSize = 14.sp, color = colors.onSurfaceVariant)
                }
                previousMonth = month
            }
            diaryCards(records, model::read)
        }
    }
}

internal fun LazyListScope.diaryCards(entries: List<DiarySummary>, read: (Long) -> Unit) {
    items(entries, key = { it.id }) { entry ->
        Surface(onClick = { read(entry.id) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).animateItem(),
            shape = MaterialTheme.shapes.medium) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp).height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.widthIn(min = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(entry.day.dayOfMonth.toString().padStart(2, '0'), fontSize = 22.sp, lineHeight = 26.sp,
                        fontWeight = FontWeight.Medium)
                    Text(entry.day.weekday, fontSize = 13.sp, lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(entry.time.format(diaryTime), fontSize = 12.sp, lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                VerticalDivider(thickness = Dp.Hairline)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val hasTitle = entry.title.isNotBlank()
                    if (hasTitle) Text(entry.title, fontSize = 16.sp, lineHeight = 23.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(entry.preview.trimStart(), fontSize = 15.sp, lineHeight = 22.sp,
                        maxLines = if (hasTitle) 2 else 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ReadingPage(entry: DiaryEntry, back: () -> Unit, edit: () -> Unit, delete: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            BackButton(back)
            Spacer(Modifier.weight(1f))
            WriteButton("编辑日记", edit)
            IconButton(delete) { Icon(Icons.Outlined.Delete, "删除日记", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp)) {
            Timestamp(entry)
            if (entry.title.isNotBlank()) Text(entry.title, Modifier.padding(top = 24.dp), fontSize = 23.sp,
                lineHeight = 32.sp, fontWeight = FontWeight.SemiBold)
            Text(entry.body, Modifier.padding(top = 22.dp), fontSize = 17.sp, lineHeight = 33.sp)
        }
    }
}

@Composable
internal fun Timestamp(entry: DiaryEntry) {
    Text("${entry.day.fullDate}　${entry.day.weekday}　${entry.time.format(diaryTime)}",
        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
