package com.pace.app.feature.diary

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun MonthPage(
    model: DiaryViewModel, days: Map<LocalDate, List<DiarySummary>>, selected: LocalDate,
    today: LocalDate, state: LazyListState, back: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val month = YearMonth.from(selected)
    val records = days[selected].orEmpty()
    Column(Modifier.fillMaxSize()) {
        CalendarToolbar("${month.year}年${month.monthValue}月", false, back,
            change = { model.month(month.plusMonths(it).selection(days.keys)) },
            toggle = { model.year(month.year) }, today = { model.month(today) })
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = 24.dp, start = 16.dp, end = 16.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    for (weekday in "日一二三四五六") Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(weekday.toString(), fontSize = 14.sp, color = colors.onSurfaceVariant)
                    }
                }
                AnimatedContent(month, transitionSpec = {
                    val sign = if (targetState > initialState) 1 else -1
                    (slideInHorizontally { sign * it / 3 } + fadeIn(tween(200))) togetherWith
                        (slideOutHorizontally { -sign * it / 3 } + fadeOut(tween(150)))
                }, label = "切换月份") { displayed ->
                    Column {
                        for (week in displayed.weeks(days.keys)) {
                            Row(Modifier.fillMaxWidth()) {
                                for (cell in week) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    if (cell != null) DateButton(cell, cell.date == selected, cell.date == today, model::month)
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(top = 14.dp, bottom = 8.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(selected.monthDay, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = colors.primary)
                    Text(selected.weekday, Modifier.padding(start = 10.dp), color = colors.onSurfaceVariant, fontSize = 14.sp)
                    Spacer(Modifier.weight(1f))
                    if (records.isNotEmpty()) Text("${records.size} 篇", color = colors.onSurfaceVariant, fontSize = 14.sp)
                    if (selected <= today) WriteButton(if (selected == today) "写日记" else "补写日记") { model.write(selected) }
                }
            }
            if (records.isEmpty()) item {
                Text("这一天没有写日记", Modifier.padding(vertical = 24.dp), color = colors.onSurfaceVariant)
            }
            diaryCards(records, model::read)
        }
    }
}

@Composable
private fun DateButton(cell: CalendarDay, chosen: Boolean, today: Boolean, onSelect: (LocalDate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(15.dp)
    val fill by animateColorAsState(when {
        chosen -> colors.primary
        cell.written -> colors.primaryContainer
        else -> Color.Transparent
    }, tween(190), label = "选中日期")
    val ink by animateColorAsState(when {
        chosen -> colors.onPrimary
        cell.written -> colors.primary
        else -> colors.onBackground
    }, tween(190), label = "日期文字")
    val label = "${cell.date.fullDate}，${cell.date.weekday}，" +
        (if (today) "今天，" else "") + if (cell.written) "有日记" else "无日记"
    Box(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(2.dp).clip(shape)
        .background(fill).then(if (today && !chosen) Modifier.border(1.dp, colors.primary, shape) else Modifier)
        .clickable(role = Role.Button) { onSelect(cell.date) }
        .clearAndSetSemantics {
            contentDescription = label
            selected = chosen
            role = Role.Button
            onClick { onSelect(cell.date); true }
        }, contentAlignment = Alignment.Center) {
        Text(cell.date.dayOfMonth.toString(), Modifier.padding(vertical = 9.dp), fontSize = 17.sp, color = ink,
            fontWeight = if (chosen || cell.written) FontWeight.SemiBold else FontWeight.Normal)
        if (cell.written) Spacer(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
            .size(4.dp).background(ink, CircleShape))
    }
}

@Composable
internal fun YearPage(model: DiaryViewModel, days: Set<LocalDate>, today: LocalDate, back: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        CalendarToolbar("${model.year}年", true, back, change = { model.year(model.year + it.toInt()) },
            toggle = back, today = { model.month(today) })
        val scale = LocalDensity.current.fontScale
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            val columns = if (maxWidth < 330.dp || scale > 1.15f) 2 else 3
            AnimatedContent(model.year, label = "切换年份") { year ->
                LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
                    items(12) { index ->
                        val month = YearMonth.of(year, index + 1)
                        MiniMonth(month, days) { model.month(month.selection(days)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniMonth(month: YearMonth, days: Set<LocalDate>, onClick: () -> Unit) {
    val weeks = remember(month, days) { month.weeks(days) }
    val written = weeks.flatten().filterNotNull().filter { it.written }.joinToString("、") { "${it.date.dayOfMonth}日" }
    val label = "${month.year}年${month.monthValue}月，" + if (written.isEmpty()) "无日记" else "$written 有日记"
    val colors = MaterialTheme.colorScheme
    val measure = rememberTextMeasurer(cacheSize = 31)
    Column(Modifier.clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = onClick)
        .clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick { onClick(); true }
        }.padding(vertical = 4.dp)) {
        Text("${month.monthValue}月", Modifier.padding(start = 3.dp, bottom = 6.dp),
            color = colors.primary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Canvas(Modifier.fillMaxWidth().height(with(LocalDensity.current) { 108.sp.toDp() })) {
            val width = size.width / 7
            val height = size.height / 6
            val font = minOf(10.sp.toPx(), width * 0.76f).toSp()
            val style = TextStyle(fontSize = font)
            weeks.forEachIndexed { row, week ->
                week.forEachIndexed { col, cell ->
                    if (cell != null) {
                        val x = width * col
                        val y = height * row
                        if (cell.written) {
                            val top = y + 1.dp.toPx()
                            val h = height - 2.dp.toPx()
                            drawRoundRect(colors.primary, Offset(x, top), Size(width, h), CornerRadius(width * 0.35f))
                            if (cell.joinLeft) drawRect(colors.primary, Offset(x - 0.5f, top), Size(width / 2 + 1f, h))
                            if (cell.joinRight) drawRect(colors.primary, Offset(x + width / 2 - 0.5f, top), Size(width / 2 + 1f, h))
                        }
                        val number = measure.measure(cell.date.dayOfMonth.toString(), style)
                        drawText(number, color = if (cell.written) colors.onPrimary else colors.onBackground,
                            topLeft = Offset(x + (width - number.size.width) / 2, y + (height - number.size.height) / 2))
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarToolbar(
    title: String, expanded: Boolean, back: () -> Unit, change: (Long) -> Unit,
    toggle: () -> Unit, today: () -> Unit,
) {
    val unit = if (expanded) "年" else "月"
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        val separate = maxWidth < 340.dp || LocalDensity.current.fontScale > 1.25f
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BackButton(back)
                Spacer(Modifier.weight(1f))
                if (!separate) PeriodSelector(unit, title, expanded, change, toggle)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = today, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("今天") }
            }
            if (separate) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) { PeriodSelector(unit, title, expanded, change, toggle) }
        }
    }
}

@Composable
private fun PeriodSelector(unit: String, title: String, expanded: Boolean, change: (Long) -> Unit, toggle: () -> Unit) {
    IconButton({ change(-1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "上一$unit") }
    Row(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = toggle),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
            if (expanded) "收起年历" else "展开年历", Modifier.size(20.dp))
    }
    IconButton({ change(1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "下一$unit") }
}
