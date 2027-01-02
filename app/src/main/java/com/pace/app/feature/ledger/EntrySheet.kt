package com.pace.app.feature.ledger

import android.app.TimePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.DateTimeFormatter
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.serialization.json.Json

private val itemSaver = Saver<Item, String>(save = { Json.encodeToString(it) }, restore = { Json.decodeFromString(it) })

@Composable
internal fun EntrySheet(
    model: LedgerViewModel, book: Ledger, old: Item?, today: LocalDate, selected: LocalDate?,
    managing: Boolean, manage: () -> Unit, close: () -> Unit,
) {
    val initial = remember(managing) { book }
    val original = old?.let { rememberSaveable(saver = itemSaver) { it } }
    val now = rememberSaveable { model.calendar.now() }
    var day by rememberSaveable { mutableStateOf(old?.day ?: selected ?: today) }
    var time by rememberSaveable { mutableStateOf(old?.time?.toLocalTime() ?: now.toLocalTime()) }
    var amount by rememberSaveable { mutableStateOf(old?.amount?.yuan().orEmpty()) }
    var replace by rememberSaveable { mutableStateOf(old != null) }
    var chosen by rememberSaveable { mutableStateOf(old?.category ?: initial.names(Kind.Expense).first().id) }
    val category = chosen.takeIf { it in initial.labels } ?: old?.category ?: initial.names(Kind.Expense).first().id
    val kind = initial.labels.getValue(category).kind
    val categories = initial.names(kind)
    var title by rememberSaveable { mutableStateOf(old?.title.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }
    var chosenTags by rememberSaveable { mutableStateOf(old?.tags.orEmpty().toList()) }
    val tags = chosenTags.intersect(initial.labels.keys)
    var calendar by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    if (managing) return
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val value = cents(amount)
    fun key(symbol: String) {
        val current = if (replace && symbol != "退格") "" else amount
        replace = false
        val next = when (symbol) {
            "退格" -> current.dropLast(1)
            "." -> if (current.isEmpty()) "0." else "$current."
            else -> if (current == "0") symbol else current + symbol
        }
        if (next.isEmpty() || cents(next, balance = true) != null) amount = next
    }
    fun save() {
        if (value == null) return
        val happened = if (old != null && old.day == day && time == old.time.toLocalTime()) old.happened
            else day.atTime(time).atZone(now.zone).toOffsetDateTime().toString()
        model.edit(initial, close) {
            original?.let(::requireUnchanged)
            save(Item(old?.id ?: newId(), value, happened, category, title.trim(), note.trim(), tags))
        }
    }
    LedgerSheet(if (old == null) "记账" else "编辑账目", close) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.background(colors.background, CircleShape).padding(3.dp)) {
                listOf(Kind.Expense, Kind.Income).forEach { option ->
                    val active = kind == option
                    Box(Modifier.clip(CircleShape).background(if (active) colors.primaryContainer else Color.Transparent)
                        .clickable { if (!active) chosen = initial.names(option).first().id }
                        .padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Fit(option.title, 14, color = if (active) colors.primary else colors.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Row(Modifier.clickable { calendar = true }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph("日历", colors.onSurfaceVariant, Modifier.size(17.dp))
                    Fit((if (day.year == today.year) "" else "${day.year}年") + day.shortDay, 14, Modifier.padding(start = 6.dp))
                }
                Fit(time.format(DateTimeFormatter.ofPattern("HH:mm")), 13, Modifier.clickable {
                    TimePickerDialog(context, { _, h, m -> time = LocalTime.of(h, m) }, time.hour, time.minute, true).show()
                }.padding(horizontal = 4.dp, vertical = 5.dp), colors.primary)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("¥ ", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = colors.primary)
            Fit(amount.ifEmpty { "0.00" }, 36, Modifier.weight(1f).padding(end = 5.dp),
                if (amount.isEmpty()) colors.outline else colors.onSurface, FontWeight.Bold)
            TextButton({ more = true }) {
                Text(if (old == null && title.isBlank() && note.isBlank() && tags.isEmpty()) "添加备注" else "名称与备注")
            }
        }
        if (title.isNotEmpty() || note.isNotEmpty() || tags.isNotEmpty()) {
            Hint((listOf(title, note) + tags.map { "#${initial.labels.getValue(it).name}" })
                .filter(String::isNotBlank).joinToString(" · "), Modifier.clickable { more = true })
        }
        HorizontalDivider()
        val quick = categories.take(4).let { rows ->
            if (rows.any { it.id == category }) rows else rows.take(3) + initial.labels.getValue(category)
        }
        Row {
            quick.forEach { label -> LabelCell(label, label.id == category) { chosen = label.id } }
            repeat(4 - quick.size) { Spacer(Modifier.weight(1f)) }
            Column(Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable { all = true }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(36.dp).background(colors.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Glyph("分类", colors.primary, Modifier.size(21.dp))
                }
                Fit("全部", 13, Modifier.padding(top = 5.dp))
            }
        }
        Keyboard(value != null && !model.busy, ::key, ::save)
        if (old != null) TextButton({ delete = true }, Modifier.align(Alignment.CenterHorizontally)) {
            Text("删除账目", color = colors.error)
        }
    }
    if (calendar) CalendarSheet(initial, today, day, { calendar = false }) {
        calendar = false
        day = it ?: today
    }
    if (all) LedgerSheet("${kind.title}分类", { all = false }) {
        LabelGrid(categories, category) { chosen = it.id; all = false }
        HorizontalDivider()
        TextButton(manage) { Text("管理分类与标签") }
    }
    if (more) LedgerSheet("名称、备注与标签", { more = false }) {
        OutlinedTextField(title, { title = it.take(80) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("名称") }, placeholder = { Text(initial.labels.getValue(category).name) })
        OutlinedTextField(note, { note = it.take(1000) }, Modifier.fillMaxWidth(), maxLines = 4, label = { Text("备注") })
        Heading("标签")
        val choices = initial.names(Kind.Tag)
        if (choices.isEmpty()) TextButton(manage) { Text("管理分类与标签") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { tag ->
                FilterChip(tag.id in tags, { chosenTags = if (tag.id in tags) chosenTags - tag.id else chosenTags + tag.id },
                    label = { Text(tag.name) })
            }
        }
        Button({ more = false }, Modifier.fillMaxWidth()) { Text("完成") }
    }
    if (delete && old != null) ConfirmDelete("删除这笔${initial.title(old)}？", { delete = false }) {
        model.edit(initial, close) {
            requireUnchanged(requireNotNull(original))
            delete(old.id)
        }
    }
}

@Composable
internal fun LabelGrid(labels: List<Label>, selected: String? = null, pick: (Label) -> Unit) {
    labels.chunked(5).forEach { row ->
        Row {
            row.forEach { label -> LabelCell(label, label.id == selected) { pick(label) } }
            repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun RowScope.LabelCell(label: Label, selected: Boolean, pick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.weight(1f).padding(horizontal = 2.dp).clip(MaterialTheme.shapes.small)
        .background(if (selected) colors.primaryContainer else Color.Transparent)
        .clickable(onClick = pick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Badge(label, 36)
        Fit(label.name, 13, Modifier.padding(top = 5.dp),
            if (selected) colors.onPrimaryContainer else colors.onSurface)
    }
}

@Composable
private fun Keyboard(enabled: Boolean, key: (String) -> Unit, save: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(248.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("123", "456", "789", "0.").forEach { keys ->
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    keys.forEach { digit ->
                        Box(Modifier.weight(if (digit == '0') 2.12f else 1f).fillMaxHeight()
                            .clip(MaterialTheme.shapes.small).background(colors.surface)
                            .clickable { key(digit.toString()) }, contentAlignment = Alignment.Center) {
                            Fit(digit.toString(), 23, weight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.height(56.dp).fillMaxWidth().clip(MaterialTheme.shapes.small).background(colors.surfaceContainer)
                .semantics { contentDescription = "退格" }.clickable { key("退格") }, contentAlignment = Alignment.Center) {
                Glyph("退格", colors.onSurface)
            }
            Button(save, Modifier.fillMaxSize(), enabled = enabled, shape = MaterialTheme.shapes.small,
                contentPadding = PaddingValues(4.dp)) { Fit("保存", 18, weight = FontWeight.Bold) }
        }
    }
}
