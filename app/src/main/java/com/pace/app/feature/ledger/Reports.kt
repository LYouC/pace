package com.pace.app.feature.ledger

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pace.app.core.designsystem.Landscape
import com.pace.app.core.designsystem.LocalDarkTheme
import java.time.format.DateTimeFormatter
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

@Composable
internal fun TodayPage(
    book: Ledger, today: LocalDate, selected: LocalDate?, list: LazyListState, calendar: () -> Unit,
    add: () -> Unit, choose: (LocalDate?) -> Unit, edit: (Item) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val month = YearMonth.from(selected ?: today)
    val totals = remember(book, month) { book.totals(book.month(month)) }
    val byDay = remember(book) { book.items.values.sortedByDescending { it.time.toInstant() }.groupBy { it.day } }
    val days = week(today, selected)
    LazyColumn(state = list, contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            Box {
                Box(Modifier.align(Alignment.BottomEnd).size(164.dp, 86.dp)) {
                    Landscape(Modifier.matchParentSize(), night = LocalDarkTheme.current)
                    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                        0f to colors.background, .36f to colors.background.copy(alpha = .75f), 1f to Color.Transparent))
                        .background(Brush.verticalGradient(0f to colors.background, .3f to Color.Transparent,
                            .8f to Color.Transparent, 1f to colors.background)))
                }
                Column(Modifier.fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f, fill = false).heightIn(min = 48.dp).clickable(onClick = calendar),
                                verticalAlignment = Alignment.CenterVertically) {
                                Fit(month.heading, 21, Modifier.weight(1f, fill = false), weight = FontWeight.Bold)
                                Icon(Icons.Default.KeyboardArrowDown, "选择日期", tint = colors.onSurfaceVariant)
                            }
                            if (selected != null) {
                                Box(Modifier.padding(horizontal = 5.dp).heightIn(min = 44.dp).clickable { choose(null) },
                                    contentAlignment = Alignment.Center) {
                                    Fit("回到今天", 13, Modifier.background(colors.primaryContainer, CircleShape)
                                        .padding(horizontal = 8.dp, vertical = 6.dp), colors.onPrimaryContainer)
                                }
                            }
                        }
                        Row(Modifier.heightIn(min = 48.dp).clickable(onClick = add),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Edit, null, tint = colors.primary, modifier = Modifier.size(20.dp))
                            Text("记账", fontWeight = FontWeight.Bold, color = colors.primary)
                        }
                    }
                    val prefix = if (month == YearMonth.from(today)) "本月" else "${month.monthValue}月"
                    Row(Modifier.padding(top = 8.dp, end = 28.dp, bottom = 12.dp)) {
                        Amount(prefix + "支出", totals.expense)
                        Amount(prefix + "收入", totals.income)
                    }
                }
            }
        }
        item {
            val series = remember(book, days) { days.associateWith { book.totals(byDay[it].orEmpty()).expense } }
            Chart(today, series, selected, choose)
            HorizontalDivider(Modifier.padding(horizontal = 18.dp))
        }
        val visible = if (selected == null) byDay else byDay.filterKeys { it == selected }
        rows(book, visible, edit)
        if (visible.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint(if (selected == null) "还没有收支记录" else "${selected.shortDay}没有收支记录")
                TextButton(add) { Text(if (selected == null) "记下第一笔" else "补记一笔") }
            }
        }
    }
}

@Composable
private fun RowScope.Amount(title: String, amount: Long, income: Boolean = false) {
    Column(Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Hint(title)
        Fit("¥ ${amount.money()}", 25, color = if (income) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            weight = FontWeight.Bold)
    }
}

@Composable
private fun Chart(today: LocalDate, series: Map<LocalDate, Long>, selected: LocalDate?, choose: (LocalDate?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scale = series.values.max().coerceAtLeast(1L)
    val first = series.keys.first()
    val last = series.keys.last()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Fit(if (last == today) "近 7 天支出" else "${first.shortDay} – ${last.shortDay}支出",
                16, Modifier.weight(1f).padding(end = 4.dp))
            Fit("合计 ¥${series.values.sum().money()}", 13, Modifier.weight(.8f, false), colors.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            series.forEach { (date, amount) ->
                val active = date == selected
                val emphasized = active || date == today
                val accent = colors.primary
                Column(Modifier.weight(1f).clip(MaterialTheme.shapes.small)
                    .background(if (active) accent.copy(alpha = .13f) else Color.Transparent)
                    .semantics { contentDescription = "${date.shortDay}支出 ${amount.yuan()} 元" }
                    .clickable { choose(if (active) null else date) }.padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(108.dp), contentAlignment = Alignment.BottomCenter) {
                        Canvas(Modifier.matchParentSize()) {
                            for (y in listOf(.25f, .625f, 1f)) {
                                drawLine(colors.outlineVariant, Offset(0f, y * size.height), Offset(size.width, y * size.height),
                                    1.dp.toPx(), pathEffect = if (y == 1f) null else PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Fit(amount.yuan().trimEnd('0').trimEnd('.'), 12,
                                Modifier.padding(bottom = 5.dp), if (active) accent else colors.onSurfaceVariant)
                            Box(Modifier.width(22.dp).height(if (amount == 0L) 0.dp else
                                (80f * amount / scale).coerceAtLeast(3f).dp).clip(RoundedCornerShape(5.dp))
                                .background(Brush.verticalGradient(listOf(accent, accent.copy(alpha = if (active) .95f else .58f)))))
                        }
                    }
                    Fit("${date.dayOfMonth}日", 13, Modifier.padding(start = 3.dp, end = 3.dp, top = 9.dp),
                        if (emphasized) accent else colors.onSurfaceVariant, if (emphasized) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
internal fun HistoryPage(
    book: Ledger, month: YearMonth, current: YearMonth, list: LazyListState, details: Boolean,
    change: (YearMonth) -> Unit, switch: (Boolean) -> Unit, edit: (Item) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val entries = remember(book, month) { book.month(month).sortedByDescending { it.time.toInstant() } }
    val totals = remember(entries, book) { book.totals(entries) }
    val categories = remember(book, entries) { book.expenses(entries) }
    LazyColumn(state = list, contentPadding = PaddingValues(vertical = 12.dp)) {
        item {
            Column(Modifier.padding(horizontal = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Fit("历史统计", 24, Modifier.weight(1f), weight = FontWeight.Bold)
                    MonthPicker(month, current, change)
                }
                Column(Modifier.padding(vertical = 14.dp).background(colors.surface, MaterialTheme.shapes.large)
                    .padding(18.dp)) {
                    Row {
                        Amount("支出", totals.expense)
                        Amount("收入", totals.income, true)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint("当月结余", Modifier.weight(1f))
                        Fit("¥ ${totals.net.money()}", 17)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    listOf("分类统计", "收支明细").forEachIndexed { index, title ->
                        val active = details == (index == 1)
                        Column(Modifier.clickable { switch(index == 1) }) {
                            Text(title, Modifier.padding(vertical = 12.dp), fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) colors.onSurface else colors.onSurfaceVariant)
                            if (active) Box(Modifier.size(54.dp, 3.dp).background(colors.primary, CircleShape))
                        }
                    }
                }
                HorizontalDivider()
                if (!details && totals.expense > 0) {
                    Row(Modifier.padding(top = 18.dp)) {
                        Hint("支出分类", Modifier.weight(1f))
                        Hint("占比 / 金额")
                    }
                }
                if (entries.isEmpty() || !details && categories.isEmpty()) {
                    Hint(if (details) "本月没有收支记录" else "本月没有支出", Modifier.padding(vertical = 32.dp).align(Alignment.CenterHorizontally))
                }
            }
        }
        if (details) rows(book, entries.groupBy { it.day }, edit)
        else items(categories, key = { it.first.id }) { (label, value) ->
            val fraction = value.toDouble() / totals.expense
            Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Badge(label)
                Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Fit(label.name, 16, Modifier.weight(1f))
                        Fit(String.format(Locale.US, "%.1f%%", 100 * fraction), 13, color = colors.onSurfaceVariant)
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { Fit(value.money(), 16) }
                    }
                    LinearProgressIndicator(progress = { fraction.toFloat() }, modifier = Modifier.fillMaxWidth(),
                        gapSize = 0.dp, drawStopIndicator = {})
                }
            }
        }
    }
}

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

private fun LazyListScope.rows(book: Ledger, grouped: Map<LocalDate, List<Item>>, edit: (Item) -> Unit) {
    grouped.toSortedMap(reverseOrder()).forEach { (day, rows) ->
        item(key = day.toString()) {
            val totals = book.totals(rows)
            val summary = buildList {
                if (totals.expense > 0) add("支出 ¥${totals.expense.money()}")
                if (totals.income > 0) add("收入 ¥${totals.income.money()}")
            }.joinToString("   ")
            Row(Modifier.fillMaxWidth().padding(start = 19.dp, end = 19.dp, top = 12.dp, bottom = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Hint(day.shortDay)
                Fit(summary, 13, Modifier.weight(1f, false).padding(start = 10.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant, FontWeight.Normal)
            }
        }
        items(rows, key = { it.id }) { row ->
            Row(Modifier.fillMaxWidth().clickable { edit(row) }.padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val label = book.category(row)
                Badge(label)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(book.title(row), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Hint("${label.name} · ${row.time.format(clockFormat)}")
                }
                val income = book.income(row)
                Fit((if (income) "+" else "−") + row.amount.money(), 18, Modifier.widthIn(max = 155.dp),
                    if (income) MaterialTheme.colorScheme.primary else LocalContentColor.current, FontWeight.Bold)
            }
        }
    }
}
