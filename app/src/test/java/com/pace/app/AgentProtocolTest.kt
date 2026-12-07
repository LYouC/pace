package com.pace.app

import com.pace.app.agent.AgentCommands
import com.pace.app.agent.AgentConversationContext
import com.pace.app.agent.AgentContext
import com.pace.app.agent.AgentToolRunner
import com.pace.app.agent.ModelFailure
import com.pace.app.agent.OpenAiModelTransport
import com.pace.app.agent.describeProposal
import com.pace.app.data.CardRow
import com.pace.app.data.MessageRow
import com.pace.app.data.ModelCredentials
import com.pace.app.data.ModelSettings
import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.domain.Arrangement
import com.pace.app.domain.Importance
import com.pace.app.domain.InvalidTask
import com.pace.app.domain.RepeatEvent
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.RepeatSchedule
import com.pace.app.domain.Task
import com.pace.app.domain.TaskError
import java.time.LocalDate
import java.time.ZoneId
import java.net.InetAddress
import java.net.Proxy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProtocolTest {
    private val date = LocalDate.of(2026, 12, 4)
    private val task = Task("report", "报告", expectedStart = date.minusDays(1), expectedEnd = date.plusDays(1))
    private val snapshot = WorkspaceSnapshot(tasks = listOf(task))
    private val proposal = """
        {"type":"adjustTask","mode":"proposal","taskId":"report","reason":"先整理材料",
         "arrangements":[{"target":{"date":"$date","scope":"整理报告材料"}}]}
    """.trimIndent()

    @Test
    fun directAndProposedSplitsCannotAddStepsUnderAStep() {
        val step = Task("step", "核对资料", parentId = task.id)
        val base = snapshot.copy(tasks = listOf(task, step))
        for (mode in listOf("direct", "proposal")) {
            val actions = AgentCommands.decodeActions("""
                [{"type":"split","mode":"$mode","taskId":"step","reason":"细化动作","steps":[{"title":"核对来源"}]}]
            """.trimIndent())
            val failure = assertThrows(InvalidTask::class.java) {
                AgentCommands.apply(base, actions, date, date)
            }
            assertEquals(TaskError.StepNestingUnavailable, failure.error)
        }
    }

    @Test
    fun invalidActionFieldTypesCannotBecomeDefaults() {
        val scheduled = Arrangement(date, task.id, 0, "核对原材料")
        val routine = Task("routine", "复习", repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), date))
        val original = WorkspaceSnapshot(
            tasks = listOf(task.copy(description = "保留背景"), routine), arrangements = listOf(scheduled),
        )
        val invalid = listOf(
            "description" to """{"type":"adjustTask","taskId":"report","patch":{"description":42}}""",
            "patch" to """{"type":"adjustTask","taskId":"report","patch":[],"arrangements":[{"fromDate":"$date","target":null}]}""",
            "scope" to """{"type":"adjustTask","taskId":"report","arrangements":[{"target":{"date":"${date.plusDays(1)}","scope":false}}]}""",
            "rule" to """{"type":"createTask","title":"复习","rule":"daily"}""",
            "weekdays" to """{"type":"updateRecurrence","taskId":"routine","rule":{"frequency":"weekly","weekdays":["1"]}}""",
            "includeChildren" to """{"type":"deleteRecurringTask","taskId":"routine","includeChildren":"true"}""",
        )
        for ((field, action) in invalid) {
            val actions = AgentCommands.decodeActions("[$action]")
            val failure = assertThrows(field, ModelFailure::class.java) { AgentCommands.apply(original, actions, date, date) }
            assertTrue(failure.message.orEmpty().contains(field))
        }

        val clear = AgentCommands.decodeActions("""
            [{"type":"adjustTask","taskId":"report","patch":{"description":"","expectedDate":null},
              "arrangements":[{"fromDate":"$date","target":null}]}]
        """.trimIndent())
        val cleared = AgentCommands.apply(original, clear, date, date)
        val updated = cleared.tasks.single { it.id == task.id }
        assertEquals("", updated.description)
        assertEquals(null, updated.expectedEnd)
        assertTrue(cleared.arrangements.isEmpty())
    }

    @Test
    fun repeatingRootUsesSkipAndRestoreWithoutLosingScopeOrProgress() {
        val routine = Task("routine", "复习", repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), date))
        val entry = Arrangement(date, routine.id, 0, "复习两道题")
        val progress = RepeatEvent(routine.id, date, progress = 2)
        val original = WorkspaceSnapshot(tasks = listOf(routine), arrangements = listOf(entry), repeatEvents = listOf(progress))
        val cancelArrangement = AgentCommands.decodeActions("""
            [{"type":"adjustTask","mode":"direct","taskId":"routine","arrangements":[{"fromDate":"$date","target":null}]}]
        """.trimIndent())
        assertThrows(ModelFailure::class.java) { AgentCommands.apply(original, cancelArrangement, date, date) }

        val skip = AgentCommands.decodeActions("""
            [{"type":"skipOccurrence","mode":"direct","taskId":"routine","dueDate":"$date"}]
        """.trimIndent())
        val skipped = AgentCommands.apply(original, skip, date, date)
        assertEquals(listOf(entry), skipped.arrangements)
        assertEquals(listOf(progress.copy(skipped = true)), skipped.repeatEvents)
        assertTrue(RepeatPlan(skipped.tasks, skipped.repeatEvents, skipped.arrangements, date).displayedArrangements().isEmpty())

        val restore = AgentCommands.decodeActions("""
            [{"type":"restoreOccurrence","mode":"direct","taskId":"routine","dueDate":"$date"}]
        """.trimIndent())
        val restored = AgentCommands.apply(skipped, restore, date, date)
        assertEquals(original, restored)
        assertEquals(listOf(entry), RepeatPlan(restored.tasks, restored.repeatEvents, restored.arrangements, date).displayedArrangements())
    }

    @Test
    fun estimatedDatesRequireAOneTimeRoot() {
        val routine = Task("routine", "复习", repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), date))
        val step = Task("step", "核对图表", parentId = task.id)
        val original = WorkspaceSnapshot(tasks = listOf(task, step, routine))
        for (id in listOf(routine.id, step.id)) {
            val adjust = AgentCommands.decodeActions("""
                [{"type":"adjustTask","mode":"direct","taskId":"$id","patch":{"expectedDate":"${date.plusDays(2)}"}}]
            """.trimIndent())
            assertThrows(ModelFailure::class.java) { AgentCommands.apply(original, adjust, date, date) }
        }
        val create = AgentCommands.decodeActions("""
            [{"type":"createTask","mode":"direct","title":"复习","rule":{"frequency":"daily"},
              "patch":{"startDate":"${date.plusDays(1)}"}}]
        """.trimIndent())
        assertThrows(ModelFailure::class.java) { AgentCommands.apply(original, create, date, date) }
    }

    @Test
    fun readTaskUsesTheCurrentRepeatScheduleAndKeepsHistorySeparate() = runBlocking {
        val yesterday = date.minusDays(1)
        val routine = Task("routine", "每日复核", repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), yesterday))
        val checked = Task("checked", "核对进度", parentId = routine.id)
        val deferred = Task("deferred", "找旧报告", parentId = routine.id)
        val skipped = Task("skipped", "核对票据", parentId = routine.id)
        val base = WorkspaceSnapshot(
            tasks = listOf(routine, checked, deferred, skipped),
            arrangements = listOf(
                Arrangement(yesterday, routine.id, 0, "上一轮原范围"),
                Arrangement(date, checked.id, 0, "检查进度表"),
                Arrangement(date, deferred.id, 1, "查找存档", deferredByTaskId = deferred.id),
                Arrangement(date, skipped.id, 2, "整理两张票据"),
            ),
            repeatEvents = listOf(
                RepeatEvent(checked.id, date, progress = 4),
                RepeatEvent(deferred.id, date, progress = 1),
                RepeatEvent(skipped.id, date, progress = 2, skipped = true),
            ),
        )
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"taskId":"routine"}""", "readTask"))
            server.enqueue(toolReply("""{"intent":"conversation","actions":[]}"""))
            server.enqueue(finalReply())
            respond(runner, credentials, base, context, optimize = false)

            server.takeRequest()
            val receipt = latestToolReceipt(server)
            val arrangements = receipt.getValue("arrangements").jsonArray.map { it.jsonObject }
            val today = arrangements.filter { it.getValue("date").jsonPrimitive.content == date.toString() }.associateBy {
                it.getValue("taskId").jsonPrimitive.content
            }
            assertEquals(setOf(routine.id, checked.id, deferred.id, skipped.id), today.keys)
            assertEquals("pending", today.getValue(routine.id).getValue("todayState").jsonPrimitive.content)
            assertEquals("每日复核", today.getValue(routine.id).getValue("scope").jsonPrimitive.content)
            assertEquals("completed", today.getValue(checked.id).getValue("todayState").jsonPrimitive.content)
            assertEquals("deferred", today.getValue(deferred.id).getValue("todayState").jsonPrimitive.content)
            assertEquals("skipped", today.getValue(skipped.id).getValue("todayState").jsonPrimitive.content)
            assertEquals("整理两张票据", today.getValue(skipped.id).getValue("scope").jsonPrimitive.content)
            val history = arrangements.single { it.getValue("date").jsonPrimitive.content == yesterday.toString() }
            assertEquals("上一轮原范围", history.getValue("scope").jsonPrimitive.content)
            assertTrue("todayState" !in history)

            assertEquals(0, receipt.getValue("task").jsonObject.getValue("progress").jsonPrimitive.int)
            assertEquals(33, receipt.getValue("task").jsonObject.getValue("progressPercent").jsonPrimitive.int)
            assertEquals(listOf(100, 25, 50), receipt.getValue("steps").jsonArray.map {
                it.jsonObject.getValue("progressPercent").jsonPrimitive.int
            })
        }
        val text = context.text()
        assertTrue(text.substringAfter("今天跳过").substringBefore("今日已完成").contains("跳过范围 整理两张票据"))
    }

    @Test
    fun previousOrdinaryResultsIdentifyAnOpenTaskWithoutAddingItToTodaysPlan() = runBlocking {
        val yesterday = date.minusDays(1)
        val report = Task("report", "项目复盘报告", description = "停点在讨论问题，下一步整理提纲。")
        val done = Task("questions", "列三个讨论问题", parentId = report.id, progress = 4)
        val next = Task("outline", "整理完整提纲", parentId = report.id)
        val legacy = Task("legacy", "旧工作", parentId = report.id, progress = 4)
        val unrelated = Task("unrelated", "整理照片")
        val base = WorkspaceSnapshot(
            tasks = listOf(report, done, next, legacy, unrelated),
            arrangements = listOf(
                Arrangement(yesterday, done.id, 0, "列三个可讨论的问题"),
                Arrangement(yesterday, next.id, 1, "曾计划写提纲", deferredByTaskId = next.id),
                Arrangement(yesterday, unrelated.id, 2, "其他任务的原安排", deferredByTaskId = unrelated.id),
            ),
            ordinaryCompletedOn = mapOf(done.id to yesterday),
        )
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "继续昨天的报告")
        val text = context.text()
        assertTrue(text.contains(report.description))
        assertTrue(text.contains("整理完整提纲 · 未完成"))
        assertTrue(text.substringAfter("最近记录的完成结果").substringBefore("相关历史安排").contains("记录完成 $yesterday"))
        assertTrue(text.contains("$yesterday · 整理完整提纲 · 曾计划写提纲 · 曾暂移"))
        assertTrue("其他任务的原安排" !in text)
        assertTrue(context.analysisRootIds.isEmpty())
        assertTrue(!context.hasTodayWork)

        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"taskId":"report"}""", "readTask"))
            server.enqueue(toolReply("""{"intent":"conversation","actions":[]}"""))
            server.enqueue(finalReply())
            respond(runner, credentials, base, context, optimize = false)
            server.takeRequest()
            val receipt = latestToolReceipt(server)
            val steps = receipt.getValue("steps").jsonArray.map { it.jsonObject }.associateBy { it.getValue("id").jsonPrimitive.content }
            assertEquals(yesterday.toString(), steps.getValue(done.id).getValue("completedOn").jsonPrimitive.content)
            assertTrue("completedOn" !in receipt.getValue("task").jsonObject)
            assertTrue("completedOn" !in steps.getValue(legacy.id))
        }
    }

    @Test
    fun readTaskShowsInheritedRepeatRuleAndActualOccurrencePermissions() = runBlocking {
        val monday = date.minusDays(4)
        val future = date.plusDays(1)
        val routine = Task("routine", "复核报表", repeatSchedule = RepeatSchedule(
            RepeatRule(RepeatFrequency.Weekly, weekdays = setOf(date.dayOfWeek, monday.dayOfWeek)), monday.minusWeeks(10),
        ))
        val step = Task("step", "检查汇总", parentId = routine.id)
        val bounded = Task("bounded", "复习", repeatSchedule = RepeatSchedule(
            RepeatRule(RepeatFrequency.DateRange, start = future, end = future.plusDays(2)), date,
        ))
        val expired = Task("expired", "整理资料", repeatSchedule = RepeatSchedule(
            RepeatRule(RepeatFrequency.DateRange, start = monday, end = monday.plusDays(1)), date,
        ))
        val olderRounds = (1L..10L).map {
            val due = monday.minusWeeks(it)
            RepeatEvent(routine.id, due, progress = 4, completedOn = due)
        }
        val saved = WorkspaceSnapshot(
            tasks = listOf(routine, step, bounded, expired),
            arrangements = listOf(Arrangement(date, step.id, 0, "检查汇总")),
            repeatEvents = olderRounds + RepeatEvent(routine.id, monday, progress = 4, completedOn = monday.plusDays(1)),
        )
        val completed = AgentCommands.apply(saved, AgentCommands.decodeActions("""
            [{"type":"setOccurrenceDone","mode":"direct","taskId":"routine","dueDate":"$date","done":true},
             {"type":"split","mode":"direct","taskId":"routine","steps":[{"title":"核查数据来源"}]}]
        """.trimIndent()), date, date)
        val rejected = listOf(
            TaskError.ParentCompleted to """{"type":"setOccurrenceDone","taskId":"step","dueDate":"$date","done":false}""",
            TaskError.RepeatUnavailable to """{"type":"setOccurrenceDone","taskId":"bounded","dueDate":"$future","done":true}""",
            TaskError.RepeatUnavailable to """{"type":"updateRecurrence","taskId":"step","rule":{"frequency":"daily"}}""",
        )
        for ((reason, action) in rejected) {
            val failure = assertThrows(InvalidTask::class.java) {
                AgentCommands.apply(completed, AgentCommands.decodeActions("[$action]"), date, date)
            }
            assertEquals(reason, failure.error)
        }
        val context = AgentContext(completed, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            listOf(routine.id, step.id, bounded.id, expired.id).forEach { id ->
                server.enqueue(toolReply("""{"taskId":"$id"}""", "readTask"))
            }
            server.enqueue(toolReply("""{"intent":"conversation","actions":[]}"""))
            server.enqueue(finalReply())
            respond(runner, credentials, completed, context, optimize = false)

            server.takeRequest()
            val parent = latestToolReceipt(server)
            val rule = parent.getValue("repeatRule").jsonObject
            assertEquals("weekly", rule.getValue("frequency").jsonPrimitive.content)
            assertEquals(listOf(1, 5), rule.getValue("weekdays").jsonArray.map { it.jsonPrimitive.int })
            assertEquals("true", rule.getValue("editable").jsonPrimitive.content)
            assertEquals("true", parent.getValue("canAct").jsonPrimitive.content)
            val children = parent.getValue("steps").jsonArray.map { it.jsonObject }
            assertEquals(listOf("检查汇总", "核查数据来源"), children.map { it.getValue("title").jsonPrimitive.content })
            assertTrue(children.all {
                it.getValue("progressPercent").jsonPrimitive.int == 100 && it.getValue("canAct").jsonPrimitive.content == "false"
            })
            val history = parent.getValue("completedRounds").jsonArray.map { it.jsonObject }
            assertEquals(12, parent.getValue("completedCount").jsonPrimitive.int)
            assertEquals(10, history.size)
            assertEquals(listOf(date.toString(), monday.toString()), history.take(2).map { it.getValue("dueDate").jsonPrimitive.content })
            assertEquals(monday.plusDays(1).toString(), history[1].getValue("completedOn").jsonPrimitive.content)

            val child = latestToolReceipt(server)
            assertEquals(routine.id, child.getValue("repeatRule").jsonObject.getValue("rootId").jsonPrimitive.content)
            assertEquals("false", child.getValue("repeatRule").jsonObject.getValue("editable").jsonPrimitive.content)
            assertEquals("false", child.getValue("canAct").jsonPrimitive.content)
            assertEquals(date.toString(), child.getValue("dueDate").jsonPrimitive.content)

            val futureRoot = latestToolReceipt(server)
            val range = futureRoot.getValue("repeatRule").jsonObject
            assertEquals("range", range.getValue("frequency").jsonPrimitive.content)
            assertEquals(future.toString(), range.getValue("start").jsonPrimitive.content)
            assertEquals(future.plusDays(2).toString(), range.getValue("end").jsonPrimitive.content)
            assertEquals("false", futureRoot.getValue("ended").jsonPrimitive.content)
            assertEquals(future.toString(), futureRoot.getValue("nextDue").jsonPrimitive.content)
            val expiredRoot = latestToolReceipt(server)
            assertEquals("true", expiredRoot.getValue("ended").jsonPrimitive.content)
            assertEquals("false", expiredRoot.getValue("canAct").jsonPrimitive.content)
            assertTrue("dueDate" !in expiredRoot || expiredRoot["dueDate"].toString() == "null")
            assertEquals("false", futureRoot.getValue("canAct").jsonPrimitive.content)
        }
    }

    @Test
    fun optimizedMiddleDateCandidatePreparesAProposalOverHttpsWithoutWriting() = runBlocking {
        val context = AgentContext(snapshot, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            val direct = proposal.replace("\"proposal\"", "\"direct\"")
            server.enqueue(toolReply("""{"intent":"changes","actions":[$direct]}"""))
            server.enqueue(toolReply("""{"intent":"changes","actions":[$proposal]}"""))
            server.enqueue(finalReply())

            val reply = respond(runner, credentials, snapshot, context, optimize = true)

            assertTrue(context.hasTodayWork)
            assertEquals(emptyList<Any>(), reply.direct)
            assertEquals("报告", reply.adjustments.single().taskTitle)
            assertTrue(snapshot.arrangements.isEmpty())
            assertEquals("/v1/chat/completions", server.takeRequest().path)
            assertTrue(server.takeRequest().body.readUtf8().contains("一键优化只允许提出建议"))
            val finalPayload = Json.parseToJsonElement(server.takeRequest().body.readUtf8()) as JsonObject
            assertTrue("tools" !in finalPayload)
        }
    }

    @Test
    fun canFindAnUnscheduledTaskByPartialNameBeforeAskingWhatIsBlockingIt() = runBlocking {
        val expense = Task("expense", "填写报销单", description = "发票已齐")
        val privateTask = Task("unrelated", "个人记录", description = "与报销无关的说明")
        val previous = Task("previous", "填写报销单（上月）", progress = 4)
        val entries = (1..12).map { Task("older-$it", "上月报销记录 $it") }
        val base = WorkspaceSnapshot(tasks = listOf(previous, expense, privateTask) + entries)
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "", "报销一直没开始，好烦。")
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"query":"报销","taskId":"expense"}""", "readTask"))
            server.enqueue(toolReply("""{"query":"报销"}""", "readTask"))
            server.enqueue(toolReply("""{"query":"填写报销单"}""", "readTask"))
            server.enqueue(toolReply("""{"taskId":"expense"}""", "readTask"))
            server.enqueue(toolReply("""{"intent":"conversation","actions":[]}"""))
            server.enqueue(sse("""{"choices":[{"delta":{"content":"发票已齐。现在填写时卡在哪一栏？"},"finish_reason":"stop"}]}"""))

            val reply = respond(runner, credentials, base, context, optimize = false, text = "报销一直没开始，好烦。")
            val initial = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            val prompt = initial.getValue("messages").jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content
            assertTrue(!prompt.contains(expense.description))
            assertEquals("请只提供 taskId 或 query", latestToolReceipt(server).getValue("reason").jsonPrimitive.content)
            val lookup = latestToolReceipt(server)
            assertTrue(lookup.toString(), "matches" in lookup)
            val matches = lookup.getValue("matches").jsonArray
            assertEquals(10, matches.size)
            assertEquals("true", lookup.getValue("hasMore").toString())
            assertTrue(matches.any { it.jsonObject.getValue("id").jsonPrimitive.content == expense.id })
            assertTrue(matches.none { "description" in it.jsonObject })
            assertTrue(matches.none { it.jsonObject["id"]?.jsonPrimitive?.content == privateTask.id })
            val exact = latestToolReceipt(server).getValue("matches").jsonArray.first().jsonObject
            assertEquals(expense.id, exact.getValue("id").jsonPrimitive.content)
            assertEquals(expense.title, exact.getValue("title").jsonPrimitive.content)
            val task = latestToolReceipt(server).getValue("task").jsonObject
            assertEquals(expense.description, task.getValue("description").jsonPrimitive.content)
            assertEquals("0", latestToolReceipt(server).getValue("direct").toString())
            assertTrue(reply.adjustments.isEmpty())
            assertEquals("发票已齐。现在填写时卡在哪一栏？", reply.text)
            assertTrue(prompt.contains("可能影响下一步的具体卡点"))
            assertTrue(prompt.contains("以用户本轮表达为准"))
        }
    }

    @Test
    fun conflictingDeadlinesReturnTheOriginalWholeTaskEstimateAndOneBuffer() = runBlocking {
        val demo = Task("demo", "演示", description = "今晚必须交")
        val report = task.copy(description = "今晚必须交")
        val base = WorkspaceSnapshot(
            tasks = listOf(report, demo),
            arrangements = listOf(Arrangement(date, report.id, 0, "完成报告"), Arrangement(date, demo.id, 1, "完成演示")),
        )
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            val estimates = """{"availableMinutes":180,"tasks":[{"taskId":"report","minutes":240},{"taskId":"demo","minutes":120}]}"""
            server.enqueue(toolReply(estimates.replace("180", "\"180\""), "calculateCapacity"))
            server.enqueue(toolReply(estimates.replace("\"minutes\":120", "\"minutes\":120,\"includesSteps\":{}"), "calculateCapacity"))
            server.enqueue(toolReply(estimates, "calculateCapacity"))
            server.enqueue(toolReply("""{"intent":"conversation","actions":[]}"""))
            server.enqueue(finalReply())

            val text = "今天只剩三小时，报告还要四小时，演示还要两小时。这两件都得交，帮我安排一下。"
            val reply = respond(runner, credentials, base, context, optimize = false, text = text)
            assertTrue(reply.direct.isEmpty())
            assertTrue(reply.adjustments.isEmpty())
            val first = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            val messages = first.getValue("messages").jsonArray
            val prompt = messages.first().jsonObject.getValue("content").jsonPrimitive.content
            assertEquals(text, messages.last().jsonObject.getValue("content").jsonPrimitive.content)
            assertTrue(prompt.contains("核对回执中的可用分钟"))
            assertTrue(prompt.contains("保留已确认的硬截止"))
            assertTrue(prompt.contains("加班和延期由用户决定"))
            assertEquals("false", latestToolReceipt(server).getValue("ok").toString())
            assertTrue(latestToolReceipt(server).getValue("reason").toString().contains("布尔值"))
            val capacity = latestToolReceipt(server)
            val available = capacity.getValue("availableMinutes").jsonPrimitive.int
            assertEquals(180, available)
            assertEquals(360, capacity.getValue("totalMinutes").jsonPrimitive.int)
            assertEquals(180, capacity.getValue("shortfall").jsonPrimitive.int)
            assertEquals(listOf(demo.id), capacity.getValue("fitsIndividually").jsonArray.map { it.jsonPrimitive.content })
            val counted = capacity.getValue("countedEstimates").jsonArray.associate {
                val entry = it.jsonObject
                entry.getValue("taskId").jsonPrimitive.content to entry.getValue("minutes").jsonPrimitive.int
            }
            assertEquals(mapOf(report.id to 240, demo.id to 120), counted)
            val option = capacity.getValue("conditionalAlternatives").jsonArray.single().jsonObject
            assertEquals(demo.id, option.getValue("fullTaskId").jsonPrimitive.content)
            assertEquals(demo.title, option.getValue("fullTask").jsonPrimitive.content)
            val full = option.getValue("fullTaskMinutes").jsonPrimitive.int
            val partial = option.getValue("partialWorkMinutes").jsonPrimitive.int
            val buffer = option.getValue("bufferMinutes").jsonPrimitive.int
            assertEquals(120, full)
            assertEquals(45, partial)
            assertEquals(15, buffer)
            assertEquals(available, full + partial + buffer)
        }
    }

    @Test
    fun ordinaryPlanningDoesNotDoubleCountCoveredStepsOrAdmitOutsideTasksWithoutQuery() = runBlocking {
        val report = task.copy(importance = Importance.Critical)
        val step = Task("chart", "更新两张图表", parentId = report.id)
        val done = Task("receipt", "已整理发票", progress = 4, expectedEnd = date)
        val outside = Task("call", "给同事打电话")
        val base = WorkspaceSnapshot(
            tasks = listOf(report, step, done, outside),
            arrangements = listOf(Arrangement(date, step.id, 0, "修改图表")),
        )
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            val estimate = """{"availableMinutes":25,"tasks":[{"taskId":"report","minutes":35},{"taskId":"chart","minutes":20},{"taskId":"receipt","minutes":10}]}"""
            val outsidePlan = proposal.replace("\"report\"", "\"call\"")
            server.enqueue(toolReply(estimate, "calculateCapacity"))
            val separateEstimates = estimate.replace("\"minutes\":35", "\"minutes\":35,\"includesSteps\":false")
            server.enqueue(toolReply(separateEstimates, "calculateCapacity"))
            server.enqueue(toolReply("{}", "readUpcomingTasks"))
            server.enqueue(toolReply("""{"intent":"changes","actions":[$outsidePlan]}"""))
            server.enqueue(toolReply("""{"intent":"conversation","actions":[]}"""))
            server.enqueue(finalReply())

            val reply = respond(runner, credentials, base, context, optimize = false)
            assertTrue(reply.adjustments.isEmpty())
            val first = Json.parseToJsonElement(server.takeRequest().body.readUtf8()) as JsonObject
            val prompt = ((first["messages"] as JsonArray).first() as JsonObject).getValue("content").toString()
            assertTrue(prompt.contains("进度 0% · 重要性 关键"))
            assertTrue(prompt.contains("今日已完成"))
            assertTrue(prompt.contains("修改图表"))
            val capacity = latestToolReceipt(server)
            assertEquals("35", capacity["totalMinutes"].toString())
            assertEquals("10", capacity["shortfall"].toString())
            assertEquals("""["chart"]""", capacity["includedInOtherEstimates"].toString())
            assertTrue(capacity.getValue("conditionalAlternatives").jsonArray.isEmpty())
            val recalculated = latestToolReceipt(server)
            assertEquals("55", recalculated["totalMinutes"].toString())
            assertTrue(recalculated.getValue("includedInOtherEstimates").jsonArray.isEmpty())
            assertTrue(latestToolReceipt(server).getValue("reason").toString().contains("剩余时间"))
            assertTrue(latestToolReceipt(server).getValue("reason").toString().contains("先查询"))
        }
    }

    @Test
    fun futureQueryAdmitsEligibleWorkAndExcludesAlreadyRelatedOrDeferredWork() = runBlocking {
        val future = Task("invoice", "整理发票", expectedEnd = date.plusDays(2))
        val sibling = Task("appendix", "整理附录", parentId = task.id)
        val deferred = Task("deferred", "暂移的任务", expectedStart = date.plusDays(1))
        val base = WorkspaceSnapshot(
            tasks = listOf(task, future, sibling, deferred),
            arrangements = listOf(
                Arrangement(date.plusDays(1), sibling.id, 0, sibling.title),
                Arrangement(date, deferred.id, 0, deferred.title, deferredByTaskId = deferred.id),
            ),
        )
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            val futurePlan = proposal.replace("\"report\"", "\"invoice\"")
            server.enqueue(toolReply("{}", "readUpcomingTasks"))
            server.enqueue(toolReply("""{"intent":"changes","actions":[$futurePlan]}"""))
            server.enqueue(finalReply())

            val reply = respond(runner, credentials, base, context, optimize = false)
            assertEquals(future.id, reply.adjustments.single().taskId)
            server.takeRequest()
            val candidates = latestToolReceipt(server, array = true) as JsonArray
            assertEquals(listOf("\"invoice\""), candidates.map { (it as JsonObject)["id"].toString() })
        }
    }

    @Test
    fun futureQueryReturnsMatchedArrangementsAndKeepsDeferredBranchesOut() = runBlocking {
        val project = Task("project", "整理档案")
        val deferred = Task("deferred-step", "纸质材料", parentId = project.id)
        val blocked = Task("blocked-child", "扫描收据", parentId = deferred.id)
        val candidate = Task("future-step", "整理会议录音", parentId = project.id)
        val covered = Task("covered-step", "报告附录", parentId = task.id)
        val dated = Task("dated", "做下次会议提纲", expectedStart = date.plusDays(2))
        val outside = Task("outside", "还书", expectedEnd = date.plusDays(4))
        val match = Arrangement(date.plusDays(3), candidate.id, 1, "校对访谈记录前两页")
        val base = WorkspaceSnapshot(
            tasks = listOf(task, project, deferred, blocked, candidate, covered, dated, outside),
            arrangements = listOf(
                Arrangement(date, deferred.id, 0, "整理纸质材料", deferredByTaskId = deferred.id),
                Arrangement(date.plusDays(1), blocked.id, 0, "扫描两张收据"),
                Arrangement(date.plusDays(1), covered.id, 1, "核对附录"),
                Arrangement(date.plusDays(2), candidate.id, 0, "已暂移的范围", deferredByTaskId = candidate.id),
                match,
                Arrangement(date.plusDays(4), candidate.id, 0, "窗口外的范围"),
            ),
        )
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"availableMinutes":60,"tasks":[{"taskId":"report","minutes":20}]}""", "calculateCapacity"))
            server.enqueue(toolReply("""{"days":3}""", "readUpcomingTasks"))
            server.enqueue(toolReply("""
                {"intent":"changes","actions":[{"type":"adjustTask","mode":"proposal","taskId":"future-step",
                 "reason":"今天有余量，可以先校对一页",
                 "arrangements":[{"target":{"date":"$date","scope":"先校对访谈记录第一页"}}]}]}
            """.trimIndent()))
            server.enqueue(finalReply())
            val card = respond(runner, credentials, base, context, optimize = true).adjustments.single()

            server.takeRequest()
            assertEquals("40", latestToolReceipt(server)["remainingMinutes"].toString())
            val candidates = (latestToolReceipt(server, array = true) as JsonArray).map { it.jsonObject }
            assertEquals(listOf(candidate.id, dated.id), candidates.map { it.getValue("id").jsonPrimitive.content })
            val upcoming = candidates.first().getValue("arrangements").jsonArray.single().jsonObject
            assertEquals(match.date.toString(), upcoming.getValue("date").jsonPrimitive.content)
            assertEquals(match.scope, upcoming.getValue("scope").jsonPrimitive.content)
            assertEquals(date.plusDays(2).toString(), candidates.last().getValue("startDate").jsonPrimitive.content)
            assertTrue(candidates.last().getValue("arrangements").jsonArray.isEmpty())

            val actions = AgentCommands.decodeActions(requireNotNull(card.commands))
            val accepted = AgentCommands.applyGuarded(base, actions, card.date, date, requireNotNull(card.guard), "accepted")
            assertEquals(base.tasks, accepted.tasks)
            assertEquals(base.arrangements, accepted.arrangements.filter { it.date != date || it.taskId != candidate.id })
            val added = accepted.arrangements.single { it.date == date && it.taskId == candidate.id }
            assertEquals("先校对访谈记录第一页", added.scope)
        }
    }

    @Test
    fun futureCandidatesCannotBeProposedAfterTodaysBudgetDrops() = runBlocking {
        val future = Task("invoice", "整理发票", expectedEnd = date.plusDays(1))
        val base = snapshot.copy(tasks = snapshot.tasks + future)
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        val futurePlan = proposal.replace("\"report\"", "\"invoice\"")
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"availableMinutes":60,"tasks":[{"taskId":"report","minutes":20}]}""", "calculateCapacity"))
            server.enqueue(toolReply("{}", "readUpcomingTasks"))
            server.enqueue(toolReply("""{"availableMinutes":25,"tasks":[{"taskId":"report","minutes":35}]}""", "calculateCapacity"))
            server.enqueue(toolReply("""{"intent":"changes","actions":[$futurePlan]}"""))
            server.enqueue(toolReply("""{"intent":"changes","actions":[$proposal]}"""))
            server.enqueue(finalReply())

            val reply = respond(runner, credentials, base, context, optimize = true)
            assertEquals(task.id, reply.adjustments.single().taskId)
            assertTrue(base.arrangements.isEmpty())
            server.takeRequest()
            assertEquals(40, latestToolReceipt(server).getValue("remainingMinutes").jsonPrimitive.int)
            val candidates = (latestToolReceipt(server, array = true) as JsonArray).map { it.jsonObject }
            assertEquals(future.id, candidates.single().getValue("id").jsonPrimitive.content)
            assertEquals(10, latestToolReceipt(server).getValue("shortfall").jsonPrimitive.int)
            val refused = latestToolReceipt(server)
            assertEquals("false", refused.getValue("ok").jsonPrimitive.content)
            assertTrue(refused.getValue("reason").jsonPrimitive.content.contains("余量"))
        }
    }

    @Test
    fun aPreviouslyQueriedTaskThatFitsExactlyCanBeProposedButCannotBringInMoreWork() = runBlocking {
        val future = Task("invoice", "整理发票", expectedEnd = date.plusDays(1))
        val withinLimit = Task("day-seven", "校对笔记", expectedEnd = date.plusDays(7))
        val outsideLimit = Task("day-eight", "归档资料", expectedEnd = date.plusDays(8))
        val base = snapshot.copy(tasks = snapshot.tasks + listOf(future, withinLimit, outsideLimit))
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        val futurePlan = proposal.replace("\"report\"", "\"invoice\"")
        val extraPlan = proposal.replace("\"report\"", "\"day-seven\"")
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"availableMinutes":35,"tasks":[{"taskId":"report","minutes":20}]}""", "calculateCapacity"))
            server.enqueue(toolReply("""{"days":30}""", "readUpcomingTasks"))
            server.enqueue(toolReply("""{
                "availableMinutes":35,"tasks":[{"taskId":"report","minutes":20},{"taskId":"invoice","minutes":15}]
            }""".trimIndent(), "calculateCapacity"))
            server.enqueue(toolReply("""{"intent":"changes","actions":[$futurePlan,$extraPlan]}"""))
            server.enqueue(toolReply("""{"intent":"changes","actions":[$futurePlan]}"""))
            server.enqueue(finalReply())

            val reply = respond(runner, credentials, base, context, optimize = false)
            assertEquals(future.id, reply.adjustments.single().taskId)
            assertTrue(base.arrangements.isEmpty())
            server.takeRequest()
            latestToolReceipt(server)
            val candidates = (latestToolReceipt(server, array = true) as JsonArray).map { it.jsonObject }
            assertEquals(listOf(future.id, withinLimit.id), candidates.map { it.getValue("id").jsonPrimitive.content })
            assertEquals(0, latestToolReceipt(server).getValue("remainingMinutes").jsonPrimitive.int)
            assertEquals("false", latestToolReceipt(server).getValue("ok").jsonPrimitive.content)
        }
    }

    @Test
    fun acceptingOrdinaryPlanPreservesItsDateAndGuardIgnoresUnrelatedTasks() {
        val actions = listOf(Json.parseToJsonElement(proposal) as JsonObject)
        val guard = AgentCommands.guard(snapshot, actions, date)
        val unrelated = snapshot.copy(tasks = snapshot.tasks + Task("invoice", "发票"))
        val conflicting = unrelated.copy(arrangements = listOf(Arrangement(date, task.id, 3, "别的范围")))
        assertEquals(guard, AgentCommands.guard(unrelated, actions, date))
        assertNotEquals(guard, AgentCommands.guard(conflicting, actions, date))
        val applied = AgentCommands.apply(snapshot, actions, date, date.plusDays(1))
        assertEquals(date, applied.arrangements.single().date)
        assertEquals("整理报告材料", applied.arrangements.single().scope)
    }

    @Test
    fun rescheduleCardShowsActualBeforeAndAfterWithInheritedScope() = runBlocking {
        val tomorrow = date.plusDays(1)
        val invoice = Task("invoice", "整理发票", expectedEnd = date)
        val source = Arrangement(date, invoice.id, 0, "核对发票")
        val base = WorkspaceSnapshot(tasks = listOf(invoice), arrangements = listOf(source))
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""
                {"intent":"changes","actions":[{"type":"adjustTask","mode":"proposal","taskId":"invoice","reason":"先交报告",
                 "patch":{"expectedDate":"$tomorrow"},"arrangements":[{"fromDate":"$date","target":{"date":"$tomorrow"}}]}]}
            """.trimIndent()))
            server.enqueue(finalReply())
            val card = respond(runner, credentials, base, context, optimize = false).adjustments.single()
            assertEquals("先交报告", card.reason)
            assertEquals(
                listOf("预计结束 $date → $tomorrow", "原安排 $date · 核对发票", "新安排 $tomorrow · 核对发票"),
                card.scope.lines(),
            )
            server.takeRequest()
            val receipt = latestToolReceipt(server)
            assertEquals(0, receipt.getValue("direct").jsonPrimitive.int)
            assertEquals(1, receipt.getValue("pendingCards").jsonPrimitive.int)
            val preview = receipt.getValue("proposals").jsonArray.single().jsonObject
            assertEquals(card.taskTitle, preview.getValue("taskTitle").jsonPrimitive.content)
            assertEquals(card.scope, preview.getValue("scope").jsonPrimitive.content)
            assertEquals(card.reason, preview.getValue("reason").jsonPrimitive.content)
            assertEquals(source, base.arrangements.single())
        }
    }

    @Test
    fun sameDayScopeEditPreservesFocusAndIdenticalChangesProduceNoCard() = runBlocking {
        val source = Arrangement(date, task.id, 7, "整理提纲", focused = true)
        val base = WorkspaceSnapshot(tasks = listOf(task), arrangements = listOf(source))
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        val edit = """
            {"type":"adjustTask","mode":"proposal","taskId":"report","reason":"保留提纲",
             "patch":{"expectedDate":"${task.expectedEnd}"},
             "arrangements":[{"fromDate":"$date","target":{"date":"$date","scope":"整理提纲"}}]}
        """.trimIndent()
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"intent":"changes","actions":[$edit]}"""))
            server.enqueue(finalReply())
            assertTrue(respond(runner, credentials, base, context, optimize = false).adjustments.isEmpty())
        }
        val changed = Json.parseToJsonElement(edit.replace("整理提纲", "补充提纲")) as JsonObject
        val applied = AgentCommands.apply(base, listOf(changed), date, date)
        assertEquals(task, applied.tasks.single())
        assertEquals(source.copy(scope = "补充提纲"), applied.arrangements.single())
    }

    @Test
    fun narrowingProposalCanSaveTheStepsBeforeTransferringTheOriginalArrangement() = runBlocking {
        val source = Arrangement(date, task.id, 3, "整理完整提纲", focused = true)
        val future = Arrangement(date.plusDays(1), task.id, 0, "回看提纲")
        val base = WorkspaceSnapshot(tasks = listOf(task), arrangements = listOf(source, future))
        val context = AgentContext(base, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        val change = """{"type":"split","mode":"proposal","taskId":"report","replaceToday":true,
            "reason":"先确定讨论重点","steps":[{"title":"列讨论问题","todayScope":"列三个讨论问题"}]}""".trimIndent()
        val actions = AgentCommands.decodeActions("[$change]")
        val full = AgentCommands.apply(base, actions, date, date, "accepted-card")
        val newStep = full.tasks.single { it.parentId == task.id }
        assertEquals(listOf(future, source.copy(taskId = newStep.id, scope = "列三个讨论问题")), full.arrangements)

        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"intent":"changes","actions":[$change]}"""))
            server.enqueue(finalReply())
            val card = respond(runner, credentials, base, context, optimize = false).adjustments.single()
            assertTrue(card.scope.contains("原安排 $date · 整理完整提纲"))
            assertTrue(card.scope.contains("替换 $date 的原安排 · 列三个讨论问题"))

            val guard = requireNotNull(card.guard)
            val stepsOnly = AgentCommands.acceptStepsOnly(base, actions, date, date, guard, "accepted-card")
            assertEquals(base.arrangements, stepsOnly.snapshot.arrangements)
            val step = stepsOnly.added.single()
            val remaining = stepsOnly.remaining.single()
            assertEquals("updateArrangement", remaining.getValue("type").jsonPrimitive.content)
            assertEquals(step.id, remaining.getValue("toTaskId").jsonPrimitive.content)
            val remainingGuard = AgentCommands.guard(stepsOnly.snapshot, stepsOnly.remaining, date)
            val accepted = AgentCommands.applyGuarded(
                stepsOnly.snapshot, stepsOnly.remaining, date, date.plusDays(1), remainingGuard, "accepted-card",
            )
            assertEquals(stepsOnly.snapshot.tasks, accepted.tasks)
            assertEquals(listOf(future, source.copy(taskId = step.id, scope = "列三个讨论问题")), accepted.arrangements)
            assertEquals(
                listOf("原安排 $date · 整理完整提纲", "新安排 $date · 列讨论问题 · 列三个讨论问题"),
                describeProposal(stepsOnly.remaining, stepsOnly.snapshot, accepted, date).lines(),
            )

            val missingSource = base.copy(arrangements = listOf(future))
            assertEquals(TaskError.ArrangementSourceMissing, assertThrows(InvalidTask::class.java) {
                AgentCommands.apply(missingSource, actions, date, date, "accepted-card")
            }.error)
        }
    }

    @Test
    fun confirmationToolReportsTheMissingSourceBeforeGeneratingAReply() = runBlocking {
        val tomorrow = date.plusDays(1)
        val arrangement = Arrangement(date, task.id, 0, "核对材料")
        val original = snapshot.copy(arrangements = listOf(arrangement))
        val move = """{"type":"adjustTask","mode":"proposal","taskId":"report",
            "arrangements":[{"fromDate":"$date","target":{"date":"$tomorrow"}}]}"""
        val action = Json.parseToJsonElement(move) as JsonObject
        val card = CardRow(
            "card", "source-message", task.id, task.title, date.toString(),
            "移动安排", "先休息", "Pending", commands = JsonArray(listOf(action)).toString(),
            guard = AgentCommands.guard(original, listOf(action), date),
        )
        val context = AgentContext(snapshot, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""
                {"intent":"changes","actions":[{"type":"resolve","mode":"direct","proposalId":"source-message",
                 "cardIds":["card"],"decision":"accept"}]}
            """.trimIndent()))
            server.enqueue(toolReply("""{"intent":"conversation","actions":[]}"""))
            server.enqueue(finalReply())

            val result = respond(runner, credentials, snapshot, context, optimize = false, pending = listOf(card))
            assertTrue(result.decisions.isEmpty())
            server.takeRequest()
            assertTrue(latestToolReceipt(server).getValue("reason").toString().contains("原安排已不存在"))
        }
    }

    @Test
    fun partialConfirmationRequiresASplitAction() = runBlocking {
        val commands = """[{"type":"adjustTask","mode":"proposal","taskId":"report","patch":{"title":"split"}}]"""
        val card = CardRow(
            "card", "message", task.id, task.title, date.toString(),
            "名称改为 split", "改名", "Pending", commands = commands,
            guard = AgentCommands.guard(snapshot, AgentCommands.decodeActions(commands), date),
        )
        val context = AgentContext(snapshot, date.atStartOfDay(ZoneId.of("Asia/Shanghai")), null, null, "")
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""
                {"intent":"changes","actions":[{"type":"resolve","mode":"direct","proposalId":"message",
                 "cardIds":["card"],"decision":"acceptStepsOnly"}]}
            """.trimIndent()))
            server.enqueue(toolReply("""{"intent":"conversation","actions":[]}"""))
            server.enqueue(finalReply())

            val result = respond(runner, credentials, snapshot, context, optimize = false, pending = listOf(card))
            assertTrue(result.decisions.isEmpty())
            server.takeRequest()
            assertTrue(latestToolReceipt(server).getValue("reason").toString().contains("没有可独立接受的拆分"))
        }
    }

    private suspend fun withHttps(
        block: suspend (MockWebServer, AgentToolRunner, ModelCredentials) -> Unit,
    ) {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory(), false)
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val url = server.url("/v1").newBuilder().host("127.0.0.1").build().toString()
            val credentials = ModelCredentials(ModelSettings(url, "pace-test", true), "fake-key")
            block(server, AgentToolRunner(OpenAiModelTransport(client)), credentials)
        }
    }

    private suspend fun respond(
        runner: AgentToolRunner, credentials: ModelCredentials, snapshot: WorkspaceSnapshot,
        context: AgentContext, optimize: Boolean, pending: List<CardRow> = emptyList(),
        text: String = "帮我优化今天的安排",
    ): com.pace.app.agent.PreparedTurn {
        val message = MessageRow("run", "session", "User", text, 0, optimize, null, "Running")
        return runner.respond(credentials, message, snapshot, context,
            AgentConversationContext(recent = listOf(message), pending = pending), { _, _ -> emptyList() }, {})
    }

    private fun latestToolReceipt(server: MockWebServer): JsonObject = latestToolReceipt(server, array = false) as JsonObject

    private fun latestToolReceipt(server: MockWebServer, array: Boolean): kotlinx.serialization.json.JsonElement {
        val request = Json.parseToJsonElement(server.takeRequest().body.readUtf8()) as JsonObject
        val receipt = (request["messages"] as JsonArray).last() as JsonObject
        val result = Json.parseToJsonElement((receipt["content"] as kotlinx.serialization.json.JsonPrimitive).content)
        check(array == (result is JsonArray))
        return result
    }

    private fun finalReply() = sse("""{"choices":[{"delta":{"content":"先整理已有材料。"},"finish_reason":"stop"}]}""")

    private fun toolReply(arguments: String, name: String = "prepareTurn"): MockResponse {
        val pieces = listOf(arguments.take(45), arguments.drop(45))
        val frames = pieces.mapIndexed { index, content ->
            buildJsonObject {
                put("choices", JsonArray(listOf(buildJsonObject {
                    put("delta", buildJsonObject {
                        put("tool_calls", JsonArray(listOf(buildJsonObject {
                            put("index", 0)
                            if (index == 0) put("id", "tool1")
                            put("function", buildJsonObject {
                                if (index == 0) put("name", name)
                                put("arguments", content)
                            })
                        })))
                    })
                })))
            }.toString()
        }
        return sse(*frames.toTypedArray())
    }

    private fun sse(vararg frames: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(frames.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")
}
