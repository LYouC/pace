package com.pace.app.feature.ledger

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.serialization.typeToken
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class Lookup(
    val mode: String,
    val from: String? = null,
    val to: String? = null,
    val keyword: String? = null,
    val offset: Int = 0,
)

@Serializable
internal data class Action(
    val type: String,
    val id: String? = null,
    val ids: List<String>? = null,
    val amount: String? = null,
    val kind: String? = null,
    val category: String? = null,
    val date: String? = null,
    val time: String? = null,
    val title: String? = null,
    val note: String? = null,
    val tags: List<String>? = null,
    val name: String? = null,
    val transfer: String? = null,
)

@Serializable
internal data class Batch(val actions: List<Action>)

internal class LedgerTools(private val base: Ledger, private val now: ZonedDateTime) {
    var book = base
        private set
    private val visible = mutableSetOf<String>()
    var failure: String? = null
        private set

    fun registry() = ToolRegistry {
        tool(ledgerTool<Lookup>("lookup", """
            mode=catalog 查全部分类、标签和 ID，balance 查当前总余额，summary 只查收支合计和支出分类，
            details 返回匹配的流水与 ID，每页 20 笔。summary 和 details 可传 from 和 to（含当天的 YYYY-MM-DD，省略的端点不限），
            keyword 匹配名称、备注、分类或标签。翻页用 offset。按需查询，优先用 summary。
        """.trimIndent(), ::lookup))
        tool(ledgerTool<Batch>("changeLedger", """
            有明确写入意图时才用，把同一轮的所有操作按顺序放入一次 actions，全部成功才会保存。
            type=add 新增，必填 amount（正数元字符串）、kind（支出或收入）、category（已有同方向分类名）。
            选填 title、date（YYYY-MM-DD）、time（HH:mm）、note、tags（标签名数组，可创建）。
            edit 修改，必填从 details 查到的 id，只填要改的字段，空字符串清空备注，[] 清空标签。delete 删除，必填 id。
            merge 合并，ids 数组首笔保留分类和时间，同方向金额相加，不可跨越余额校正时刻，可指定 title。
            createLabel 新建，填 kind（收入、支出或标签）和 name。renameLabel 填 catalog 返回的 id 和新 name。
            removeLabel 删除标签或分类，填 id，在用分类需填转入分类 ID transfer。
            示例 {"actions":[{"type":"add","amount":"28.00","kind":"支出","category":"餐饮","title":"午饭"}]}
        """.trimIndent(), ::change))
    }

    fun lookup(query: Lookup): JsonElement = with(book) {
        when (query.mode) {
            "balance" -> buildJsonObject { put("余额", balance()?.yuan() ?: "未设置") }
            "catalog" -> buildJsonArray {
                labels.values.forEach {
                    visible.add(it.id)
                    add(buildJsonObject { put("id", it.id); put("kind", it.kind.title); put("name", it.name) })
                }
            }
            "summary", "details" -> {
                val from = query.from?.let(LocalDate::parse) ?: LocalDate.MIN
                val to = query.to?.let(LocalDate::parse) ?: LocalDate.MAX
                require(from <= to && query.offset >= 0) { "请检查日期范围和分页" }
                val rows = items.values.filter { row ->
                    row.day in from..to && (query.keyword == null ||
                        listOf(row.title, row.note, category(row).name).any { query.keyword in it } ||
                        row.tags.any { query.keyword in labels.getValue(it).name })
                }
                buildJsonObject {
                    val sums = totals(rows)
                    put("支出", sums.expense.yuan())
                    put("收入", sums.income.yuan())
                    put("结余", sums.net.yuan())
                    if (query.mode == "summary") {
                        putJsonObject("支出分类") { expenses(rows).forEach { (label, sum) -> put(label.name, sum.yuan()) } }
                    } else {
                        val page = rows.sortedByDescending { it.time.toInstant() }.drop(query.offset).take(20)
                        putJsonArray("details") {
                            page.forEach { row ->
                                visible.add(row.id)
                                add(buildJsonObject {
                                    put("id", row.id)
                                    put("title", title(row))
                                    put("category", category(row).name)
                                    put("amount", signed(row).yuan())
                                    put("happened", row.happened)
                                    put("note", row.note)
                                    putJsonArray("tags") { row.tags.forEach { add(labels.getValue(it).name) } }
                                })
                            }
                        }
                        if (query.offset + page.size < rows.size) put("nextOffset", query.offset + page.size)
                    }
                }
            }
            else -> throw IllegalArgumentException("未知查询")
        }
    }

    private fun checked(id: String?): String = id?.takeIf { it in visible } ?: errorMissing()

    fun change(batch: Batch): JsonElement {
        require(book == base) { "请将整轮操作一次提交" }
        require(batch.actions.isNotEmpty()) { "缺少要执行的操作" }
        val result = batch.actions.fold(base) { ledger, action -> ledger.perform(action) }
        book = result
        return buildJsonObject {
            put("staged", true)
            put("count", batch.actions.size)
        }
    }

    private fun Ledger.perform(a: Action): Ledger {
        fun kind() = Kind.entries.firstOrNull { it.title == a.kind } ?: errorMissing()
        return when (a.type) {
            "add", "edit" -> {
                val old = if (a.type == "edit") items[checked(a.id)] ?: errorMissing() else null
                val direction = if (a.kind == null && old != null) category(old).kind else kind()
                val label = names(direction).firstOrNull { label ->
                    if (a.category == null) label.id == old?.category else label.name == a.category
                } ?: throw IllegalArgumentException("请核对分类")
                val value = if (a.amount == null && old != null) old.amount
                    else requireNotNull(cents(a.amount.orEmpty())) { "缺少有效金额" }
                val previous = old?.time ?: now.toOffsetDateTime()
                val day = a.date?.let(LocalDate::parse) ?: previous.toLocalDate()
                require(day <= now.toLocalDate()) { "不能记未来日期" }
                val time = a.time?.let(LocalTime::parse) ?: previous.toLocalTime()
                val occurred = if (a.time == null && a.date == null) previous
                    else day.atTime(time).atZone(now.zone).toOffsetDateTime()
                var updated = this
                val tags = a.tags?.map { name ->
                    val tag = updated.names(Kind.Tag).find { it.name == name } ?: Label(name = name.trim(), kind = Kind.Tag)
                    updated = updated.save(tag)
                    tag.id
                }?.toSet() ?: old?.tags.orEmpty()
                updated.save(Item(old?.id ?: newId(), value, occurred.toString(), label.id,
                    a.title?.trim() ?: old?.title.orEmpty(), a.note ?: old?.note.orEmpty(), tags))
            }
            "delete" -> delete(checked(a.id))
            "merge" -> merge(a.ids.orEmpty().map(::checked).toSet(), a.title)
            "createLabel" -> save(Label(name = a.name.orEmpty().trim(), kind = kind()))
            "renameLabel" -> save((labels[checked(a.id)] ?: errorMissing()).copy(name = a.name.orEmpty().trim()))
            "removeLabel" -> remove(checked(a.id), a.transfer?.let(::checked))
            else -> throw IllegalArgumentException("请选择支持的记账操作")
        }
    }

    private inline fun <reified Args> ledgerTool(
        name: String, description: String, crossinline run: (Args) -> JsonElement,
    ) = object : Tool<Args, JsonElement>(typeToken<Args>(), typeToken<JsonElement>(), name, description) {
        override suspend fun execute(args: Args): JsonElement = try {
            run(args)
        } catch (error: IllegalArgumentException) {
            reject(error.message ?: "参数有误")
        } catch (_: DateTimeException) {
            reject("日期或时间不正确")
        }
    }

    private fun reject(reason: String): JsonElement {
        failure = reason
        return buildJsonObject { put("error", reason); put("status", "本轮取消，请说明未保存") }
    }
}

internal fun receipt(base: Ledger, next: Ledger): String {
    val diff = base.changesTo(next)
    return buildList {
        var reassigned = 0
        diff.items.after.values.forEach { row ->
            val old = diff.items.before[row.id]
            if (old != null && next.onlyLinksChanged(old, row)) {
                reassigned++
                return@forEach
            }
            val verb = if (old == null) "已记" else "已修改"
            val note = if (row.note.isEmpty()) "" else " · ${row.note}"
            val tags = row.tags.joinToString("") { " #${next.labels.getValue(it).name}" }
            add("$verb${next.category(row).kind.title}  ${next.title(row)}  ¥${row.amount.yuan()}\n" +
                "${row.day} ${row.time.toLocalTime().withSecond(0).withNano(0)} · ${next.category(row).name}$note$tags")
        }
        (diff.items.before - next.items.keys).values.forEach { add("已删除  ${base.title(it)}  ¥${it.amount.yuan()}") }
        diff.labels.after.values.forEach {
            val old = base.labels[it.id]
            add(if (old == null) "已新增${it.kind.title}  ${it.name}" else "已更名  ${old.name} → ${it.name}")
        }
        (diff.labels.before - next.labels.keys).values.forEach { add("已移除${it.kind.title}  ${it.name}") }
        if (reassigned > 0) add("已更新 $reassigned 笔流水的分类或标签")
    }.joinToString("\n")
}
