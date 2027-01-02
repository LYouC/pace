package com.pace.app.feature.ledger

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.UUID
import kotlinx.serialization.Serializable

internal fun newId() = UUID.randomUUID().toString()

internal fun cents(value: String, balance: Boolean = false): Long? {
    if (!Regex("-?[0-9]{1,12}(\\.[0-9]{0,2})?").matches(value)) return null
    return BigDecimal(value).movePointRight(2).longValueExact().takeIf { balance || it > 0 }
}

internal fun Long.yuan(): String = BigDecimal.valueOf(this, 2).toPlainString()

@Serializable
internal enum class Kind(val title: String) { Expense("支出"), Income("收入"), Tag("标签") }

@Entity(tableName = "labels")
@Serializable
internal data class Label(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val kind: Kind,
    val icon: String = "",
    val color: Int = 0,
)

internal val defaults = listOf("餐饮", "交通", "购物", "饮品", "图书", "居住", "娱乐", "医疗", "人情", "收入")
    .mapIndexed { index, name ->
        Label("builtin-$index", name, if (index == 9) Kind.Income else Kind.Expense, name,
            listOf(4, 1, 2, 4, 5, 6, 1, 7, 3, 0)[index])
    }

@Entity(tableName = "items")
@Serializable
internal data class Item(
    @PrimaryKey val id: String = newId(),
    val amount: Long,
    val happened: String,
    val category: String,
    val title: String = "",
    val note: String = "",
    val tags: Set<String> = emptySet(),
) {
    @androidx.room.Ignore
    @kotlinx.serialization.Transient
    val time: OffsetDateTime = OffsetDateTime.parse(happened)
    val day get() = time.toLocalDate()
}

@Entity(tableName = "calibration")
internal data class Calibration(val amount: Long, val happened: String, @PrimaryKey val slot: Int = 1)

internal data class Totals(val expense: Long, val income: Long) {
    val net get() = income - expense
}

internal data class Ledger(
    val items: Map<String, Item> = emptyMap(),
    val labels: Map<String, Label> = defaults.associateBy { it.id },
    val calibration: Calibration? = null,
) {
    fun category(item: Item) = labels.getValue(item.category)
    fun title(item: Item) = item.title.ifBlank { category(item).name }
    fun income(item: Item) = category(item).kind == Kind.Income
    fun signed(item: Item) = if (income(item)) item.amount else -item.amount
    fun names(kind: Kind) = labels.values.filter { it.kind == kind }
    fun month(month: YearMonth) = items.values.filter { YearMonth.from(it.day) == month }

    fun totals(rows: Collection<Item>): Totals {
        val (moneyIn, moneyOut) = rows.partition(::income)
        return Totals(moneyOut.sumOf { it.amount }, moneyIn.sumOf { it.amount })
    }

    fun expenses(rows: Collection<Item>) = rows.filterNot(::income).groupBy { it.category }
        .map { (id, group) -> labels.getValue(id) to group.sumOf { it.amount } }.sortedByDescending { it.second }

    fun balance(): Long? = calibration?.let {
        val after = OffsetDateTime.parse(it.happened).toInstant()
        it.amount + items.values.filter { row -> row.time.toInstant() > after }.sumOf(::signed)
    }

    fun save(row: Item): Ledger {
        require(row.amount in 1..99_999_999_999_999L) { "请输入有效金额，最多两位小数" }
        require(row.title.length <= 80 && row.note.length <= 1000) { "名称最多 80 字，备注最多 1000 字" }
        require(validLinks(row)) { "分类或标签已变更，请重新选择" }
        return copy(items = items + (row.id to row))
    }

    fun delete(id: String): Ledger {
        require(id in items) { "找不到这笔记录" }
        return copy(items = items - id)
    }

    // Removing a label can reassign a category or detach tags while an editor is open.
    fun onlyLinksChanged(original: Item, current: Item): Boolean =
        original.copy(
            category = if (original.category in labels) original.category else current.category,
            tags = original.tags.intersect(labels.keys),
        ) == current

    fun requireUnchanged(original: Item) {
        require(items[original.id]?.let { onlyLinksChanged(original, it) } == true) {
            "这笔账已经变更，请关闭后重新打开"
        }
    }

    fun merge(ids: Set<String>, title: String?): Ledger {
        require(ids.size >= 2) { "合并至少需要两笔" }
        val rows = ids.map { items[it] ?: errorMissing() }
        val first = rows.first()
        require(rows.all { income(it) == income(first) }) { "不能合并收入和支出" }
        calibration?.let {
            val cutoff = OffsetDateTime.parse(it.happened).toInstant()
            val later = first.time.toInstant() > cutoff
            require(rows.all { (it.time.toInstant() > cutoff) == later }) { "校正前后的账目请分别合并，以免改变余额" }
        }
        return copy(items = items - ids).save(first.copy(
            title = title ?: first.title,
            amount = rows.sumOf { it.amount },
            tags = rows.flatMap { it.tags }.toSet(),
            note = rows.map { it.note }.filter { it.isNotBlank() }.joinToString("；"),
        ))
    }

    fun save(label: Label): Ledger {
        require(label.name.isNotBlank() && label.name.length <= 30) { "名称需为 1 到 30 字" }
        require(names(label.kind).none { it.id != label.id && it.name == label.name }) { "名称已经存在" }
        require(labels[label.id]?.let { it.kind == label.kind } != false) { "分类方向不可修改" }
        return copy(labels = labels + (label.id to label))
    }

    fun remove(id: String, transfer: String? = null): Ledger {
        val label = labels[id] ?: errorMissing()
        if (label.kind != Kind.Tag) {
            require(names(label.kind).size > 1) { "请保留至少一个同方向分类" }
            if (items.values.any { it.category == id }) {
                require(transfer != id && labels[transfer]?.kind == label.kind) { "请指定转入的同方向分类" }
            }
        }
        return copy(labels = labels - id, items = items.mapValues { (_, row) ->
            when {
                row.category == id -> row.copy(category = requireNotNull(transfer))
                id in row.tags -> row.copy(tags = row.tags - id)
                else -> row
            }
        })
    }

    private fun validLinks(row: Item) = labels[row.category]?.kind?.let { it != Kind.Tag } == true &&
        row.tags.all { labels[it]?.kind == Kind.Tag }

    fun restore(change: Change): Ledger {
        val restored = copy(
            items = change.items.restore(items),
            labels = change.labels.restore(labels),
        )
        require(restored.items.values.all(restored::validLinks) &&
            restored.labels.values.distinctBy { it.kind to it.name }.size == restored.labels.size &&
            restored.names(Kind.Expense).isNotEmpty() && restored.names(Kind.Income).isNotEmpty()) { conflict }
        return restored
    }
}

internal fun errorMissing(): Nothing = throw IllegalArgumentException("找不到对应记录，请重新查询")
internal const val conflict = "账本已发生相关变更，无法直接覆盖"

@Serializable
internal data class Rows<T>(val before: Map<String, T>, val after: Map<String, T>) {
    fun restore(current: Map<String, T>): Map<String, T> {
        require((before.keys + after.keys).all { current[it] == after[it] }) { conflict }
        return current - after.keys + before
    }
}

@Serializable
internal data class Change(val items: Rows<Item>, val labels: Rows<Label>)

internal fun Ledger.changesTo(next: Ledger): Change {
    fun <T> diff(a: Map<String, T>, b: Map<String, T>) =
        Rows(a.filter { b[it.key] != it.value }, b.filter { a[it.key] != it.value })
    return Change(diff(items, next.items), diff(labels, next.labels))
}

internal fun week(today: LocalDate, selected: LocalDate?): List<LocalDate> {
    val end = if (selected == null || selected > today.minusDays(7)) today
        else minOf(today, selected.plusDays(7L - selected.dayOfWeek.value))
    return (6L downTo 0).map(end::minusDays)
}
