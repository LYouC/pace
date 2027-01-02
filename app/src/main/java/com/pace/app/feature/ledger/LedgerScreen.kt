package com.pace.app.feature.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pace.app.R
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private enum class Page(val title: String) { Today("今日记账"), History("历史统计"), Settings("设置"), Catalog("分类与标签") }

@Composable
internal fun LedgerScreen(
    model: LedgerViewModel, changes: StateFlow<Long>, themeSelector: @Composable () -> Unit,
    onModelSettings: () -> Unit, onExit: () -> Unit,
) {
    val clock by changes.collectAsStateWithLifecycle()
    var today by remember { mutableStateOf(model.calendar.today()) }
    LaunchedEffect(clock) {
        while (true) {
            val sample = model.calendar.currentDay()
            today = sample.date
            delay(sample.millisUntilNextDay)
        }
    }
    var page by rememberSaveable { mutableStateOf(Page.Today) }
    var selected by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var historyMonth by rememberSaveable { mutableStateOf<YearMonth?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    var chat by rememberSaveable { mutableStateOf(false) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var resumeEditor by rememberSaveable { mutableStateOf<Page?>(null) }
    val homeList = rememberLazyListState()
    val historyList = rememberLazyListState()
    val settingsScroll = rememberScrollState()
    val catalogScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val settings by model.settings.collectAsStateWithLifecycle()
    val current = YearMonth.from(today)
    val month = historyMonth ?: current
    fun choose(day: LocalDate?) {
        selected = day
        calendar = false
        scope.launch { homeList.scrollToItem(0) }
    }
    fun navigate(target: Page) {
        if (resumeEditor != null) {
            if (target != resumeEditor) {
                editing = null
                adding = false
            }
            resumeEditor = null
        }
        page = target
        if (target == Page.Today) choose(null)
    }
    fun leaveCatalog() {
        page = resumeEditor ?: Page.Settings
        resumeEditor = null
    }
    BackHandler {
        when (page) {
            Page.Catalog -> leaveCatalog()
            Page.Today -> if (selected != null) choose(null) else onExit()
            else -> page = Page.Today
        }
    }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        val book = model.ledger
        if (book == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (model.error == null) CircularProgressIndicator()
                else TextButton(model::connect) { Text("账本读取失败，点此重试") }
            }
            return@Surface
        }
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            Box(Modifier.fillMaxWidth().weight(1f).statusBarsPadding()) {
                when (page) {
                    Page.Today -> TodayPage(book, today, selected, homeList,
                        { calendar = true }, { adding = true }, ::choose, { editing = it.id })
                    Page.History -> HistoryPage(book, month, current, historyList, details, {
                        historyMonth = it
                        scope.launch { historyList.scrollToItem(0) }
                    }, {
                        details = it
                        scope.launch { historyList.scrollToItem(0) }
                    }, { editing = it.id })
                    Page.Settings -> LedgerSettings(model, book, settingsScroll, settings.hasKey,
                        themeSelector, onModelSettings) { page = Page.Catalog }
                    Page.Catalog -> Catalog(model, book, catalogScroll, resumeEditor != null, ::leaveCatalog)
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().background(colors.surface).navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(Page.Today, Page.History, Page.Settings).forEach { target ->
                    val active = target == page || target == Page.Settings && page == Page.Catalog
                    val tint = if (active) colors.primary else colors.onSurfaceVariant
                    Column(Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                        .selectable(active, role = Role.Tab) { navigate(target) }.padding(vertical = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(56.dp, 30.dp)
                            .background(if (active) colors.primaryContainer else Color.Transparent, CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (target == Page.Settings) Icon(Icons.Default.Settings, null, tint = tint)
                            else Glyph(if (target == Page.Today) "日历" else "统计", tint, Modifier.size(22.dp))
                        }
                        Fit(target.title, 13, Modifier.padding(start = 5.dp, end = 5.dp, top = 4.dp), tint,
                            if (active) FontWeight.Bold else FontWeight.Normal)
                    }
                }
                Box(Modifier.width(64.dp), contentAlignment = Alignment.Center) {
                    FilledIconButton({ chat = true }, Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_agent), "AI 对话", Modifier.size(26.dp))
                    }
                }
            }
        }
        if (calendar) CalendarSheet(book, today, selected ?: today, { calendar = false }, ::choose)
        val row = book.items[editing]
        if (adding || row != null) {
            EntrySheet(model, book, row, today, selected, resumeEditor != null, {
                resumeEditor = page
                page = Page.Catalog
            }) {
                editing = null
                adding = false
            }
        }
        if (chat) LedgerChat(model, settings.hasKey, onModelSettings, {
            chat = false
            resumeEditor = null
            editing = null
            adding = true
        }) { chat = false }
        model.error?.let { message ->
            val dismiss = { model.error = null }
            AlertDialog(onDismissRequest = dismiss, text = { Text(message) },
                confirmButton = { TextButton(dismiss) { Text("知道了") } })
        }
    }
}

@Composable
internal fun MonthPicker(month: YearMonth, current: YearMonth, change: (YearMonth) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ change(month.minusMonths(1)) }) { Icon(Icons.Default.KeyboardArrowLeft, "上个月") }
        Fit(month.heading, 16, Modifier.widthIn(max = 120.dp))
        IconButton({ change(month.plusMonths(1)) }, enabled = month < current) {
            Icon(Icons.Default.KeyboardArrowRight, "下个月")
        }
    }
}

@Composable
internal fun CalendarSheet(
    book: Ledger, today: LocalDate, start: LocalDate, close: () -> Unit, select: (LocalDate?) -> Unit,
) {
    val recorded = remember(book) { book.items.values.map { it.day }.toSet() }
    var month by rememberSaveable { mutableStateOf(YearMonth.from(start)) }
    val colors = MaterialTheme.colorScheme
    LedgerSheet("选择日期", close) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween) {
            MonthPicker(month, YearMonth.from(today)) { month = it }
            TextButton({ select(null) }) { Text("今天") }
        }
        Row {
            "一二三四五六日".forEach {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Hint(it.toString()) }
            }
        }
        val offset = month.atDay(1).dayOfWeek.value - 1
        repeat((month.lengthOfMonth() + offset + 6) / 7) { index ->
            Row {
                repeat(7) { cell ->
                    val day = index * 7 + cell + 1 - offset
                    if (day !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f)) else {
                        val date = month.atDay(day)
                        val tint = when {
                            date == start -> colors.onPrimary
                            date > today -> colors.outline
                            date == today -> colors.primary
                            else -> colors.onSurface
                        }
                        Column(Modifier.weight(1f).heightIn(min = 42.dp).clip(MaterialTheme.shapes.small)
                            .background(if (date == start) colors.primary else Color.Transparent)
                            .clickable(enabled = date <= today, onClickLabel = date.shortDay) { select(date) },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Fit(day.toString(), 15, color = tint)
                            Box(Modifier.padding(top = 3.dp).size(4.dp).background(
                                if (date in recorded) tint else Color.Transparent, CircleShape))
                        }
                    }
                }
            }
        }
        Hint("•  有收支记录", Modifier.align(Alignment.CenterHorizontally))
    }
}
