package com.pace.app.feature.task.agent

import com.pace.app.core.model.KoogModelTransport
import com.pace.app.core.model.ModelCredentials
import com.pace.app.core.model.ModelFailure
import com.pace.app.core.model.ModelSettings
import com.pace.app.core.model.ReplyActivity
import com.pace.app.core.model.ReplyPreview
import com.pace.app.feature.task.data.CardRow
import com.pace.app.feature.task.data.InMemoryWorkspace
import com.pace.app.feature.task.data.MessageRow
import com.pace.app.feature.task.domain.Arrangement
import com.pace.app.feature.task.domain.Importance
import com.pace.app.feature.task.domain.InvalidTask
import com.pace.app.feature.task.domain.Reminder
import com.pace.app.feature.task.domain.RepeatEvent
import com.pace.app.feature.task.domain.RepeatFrequency
import com.pace.app.feature.task.domain.RepeatPlan
import com.pace.app.feature.task.domain.RepeatRule
import com.pace.app.feature.task.domain.RepeatSchedule
import com.pace.app.feature.task.domain.Task
import com.pace.app.feature.task.domain.TaskError
import com.pace.app.feature.task.domain.TaskResult
import com.pace.app.feature.task.domain.Workspace
import com.pace.app.feature.task.domain.WorkspaceDraft
import com.pace.app.feature.task.domain.WorkspaceSnapshot
import com.pace.app.feature.task.domain.WorkspaceView
import com.pace.app.feature.task.domain.workspaceFingerprint
import com.pace.app.feature.task.reminder.notificationsAllowed
import java.net.InetAddress
import java.net.Proxy
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProtocolTest {
    private val date = LocalDate.of(2026, 12, 4)
    private val task = Task("report", "报告", expectedStart = date.minusDays(1), expectedEnd = date.plusDays(1))
    private val snapshot = WorkspaceSnapshot(tasks = listOf(task))
    private val proposal = """
        {"type":"adjustTask","taskId":"report",
         "arrangements":[{"target":{"date":"$date","scope":"整理报告材料"}}]}
    """.trimIndent()

    @Test
    fun agentCreatedStepsCanCompleteAndBackfillTheirParentsRound() = runBlocking {
        val monday = LocalDate.of(2026, 12, 7)
        var today = monday
        val storage = InMemoryWorkspace { today }
        val workspace = storage.operations
        val actions = AgentCommands.decodeActions("""
            [
              {"type":"createTask","title":"打卡","rule":{"frequency":"weekly","weekdays":[1,4]},"ref":"routine"},
              {"type":"split","taskId":"routine","steps":[{"title":"运动"},{"title":"学习"}]}
            ]
        """)
        val version = ProposalVersion("routine", "v1")
        val view = workspace.read(today)
        val proposal = AgentChangeProposal.preview(view, actions, version, null, "建立打卡")
        assertEquals(TaskResult.Saved, workspace.confirm(proposal.guard, proposal.tasks) { draft, currentDate ->
            AgentCommands.apply(draft, actions, monday, currentDate, version.id)
        })

        val current = workspace.read(today)
        val root = current.tasks.single { it.parentId == null }
        val step = current.tasks.single { it.title == "运动" }
        assertTrue(current.plan.pendingGroups.single().rows.contains(step))
        assertEquals(true, current.status(step)?.canAct)
        assertTrue(current.plan.actions(step).isEmpty())
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(step.reference, true, monday))
        assertEquals(49, workspace.read(today).tree.percent(root))
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(step.reference, false, monday))

        today = monday.plusDays(1)
        val oldRound = workspace.read(today)
        assertTrue(oldRound.plan.pendingGroups.isEmpty())
        assertEquals(monday, oldRound.status(step)?.due)
        assertEquals(true, oldRound.status(step)?.canAct)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(step.reference, true, monday))
        assertEquals(49, workspace.read(today).tree.percent(root))
        assertTrue(workspace.read(today).completedRounds(root.id).isEmpty())

        today = monday.plusDays(3)
        assertEquals(TaskResult.Failed(TaskError.RepeatUnavailable), workspace.setTaskCompleted(step.reference, false, monday))
        assertEquals(0, workspace.read(today).status(step)?.progress)
    }

    @Test
    fun stepsCannotHaveTheirOwnSteps() {
        val step = Task("step", "核对资料", parentId = task.id)
        val base = snapshot.copy(tasks = listOf(task, step))
        val actions = AgentCommands.decodeActions("""
            [{"type":"split","taskId":"step","steps":[{"title":"核对来源"}]}]
        """.trimIndent())
        val failure = assertThrows(InvalidTask::class.java) {
            AgentCommands.apply(WorkspaceDraft(base), actions, date, date).result()
        }
        assertEquals(TaskError.StepNestingUnavailable, failure.error)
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
            "importance" to """{"type":"adjustTask","taskId":"report","patch":{"importance":"invalid"}}""",
            "showProgress" to """{"type":"createTask","title":"复习","patch":{"showProgress":"true"}}""",
            "patch" to """{"type":"adjustTask","taskId":"report","patch":[],"arrangements":[{"fromDate":"$date","target":null}]}""",
            "scope" to """{"type":"adjustTask","taskId":"report","arrangements":[{"target":{"date":"${date.plusDays(1)}","scope":false}}]}""",
            "rule" to """{"type":"createTask","title":"复习","rule":"daily"}""",
            "weekdays" to """{"type":"updateRecurrence","taskId":"routine","rule":{"frequency":"weekly","weekdays":["1"]}}""",
            "includeChildren" to """{"type":"deleteTask","taskId":"routine","includeChildren":"true"}""",
        )
        for ((field, action) in invalid) {
            val actions = AgentCommands.decodeActions("[$action]")
            val failure = assertThrows(field, ModelFailure::class.java) { AgentCommands.apply(WorkspaceDraft(original), actions, date, date).result() }
            assertTrue(failure.message.orEmpty().contains(field))
        }

        val clear = AgentCommands.decodeActions("""
            [{"type":"adjustTask","taskId":"report","patch":{"description":"","expectedDate":null},
              "arrangements":[{"fromDate":"$date","target":null}]}]
        """.trimIndent())
        val cleared = AgentCommands.apply(WorkspaceDraft(original), clear, date, date).result()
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
            [{"type":"adjustTask","taskId":"routine","arrangements":[{"fromDate":"$date","target":null}]}]
        """.trimIndent())
        assertThrows(ModelFailure::class.java) { AgentCommands.apply(WorkspaceDraft(original), cancelArrangement, date, date).result() }

        val skip = AgentCommands.decodeActions("""
            [{"type":"skipOccurrence","taskId":"routine","dueDate":"$date"}]
        """.trimIndent())
        val skipped = AgentCommands.apply(WorkspaceDraft(original), skip, date, date).result()
        assertEquals(listOf(entry), skipped.arrangements)
        assertEquals(listOf(progress.copy(skipped = true)), skipped.repeatEvents)
        assertTrue(RepeatPlan(skipped.tasks, skipped.repeatEvents, skipped.arrangements, date).displayedArrangements().isEmpty())

        val restore = AgentCommands.decodeActions("""
            [{"type":"restoreOccurrence","taskId":"routine","dueDate":"$date"}]
        """.trimIndent())
        val restored = AgentCommands.apply(WorkspaceDraft(skipped), restore, date, date).result()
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
                [{"type":"adjustTask","taskId":"$id","patch":{"expectedDate":"${date.plusDays(2)}"}}]
            """.trimIndent())
            assertThrows(ModelFailure::class.java) { AgentCommands.apply(WorkspaceDraft(original), adjust, date, date).result() }
        }
        val create = AgentCommands.decodeActions("""
            [{"type":"createTask","title":"复习","rule":{"frequency":"daily"},
              "patch":{"startDate":"${date.plusDays(1)}"}}]
        """.trimIndent())
        assertThrows(ModelFailure::class.java) { AgentCommands.apply(WorkspaceDraft(original), create, date, date).result() }
    }


    @Test
    fun connectionTestUsesDraftModelAndReportsStreamUsage() = runBlocking {
        withModelTransport { server, transport, credentials ->
            val selected = credentials.copy(settings = credentials.settings.copy(reasoningEffort = "provider-custom"))
            server.enqueue(sse(
                frame("""{"content":"雨由水汽凝结形成。"}""", "stop"),
                """{"id":"test-stream","created":1760000000,"model":"pace-test","object":"chat.completion.chunk","choices":[],"usage":{
                    "prompt_tokens":12,"completion_tokens":28,"total_tokens":40,
                    "completion_tokens_details":{"reasoning_tokens":18}}}""".replace("\n", ""),
            ))
            val result = transport.test(selected)
            assertTrue(result.elapsedSeconds > 0)
            assertEquals(40L, result.totalTokens)
            assertEquals(28, result.outputTokens)
            assertEquals(18, result.reasoningTokens)
            val request = server.takeRequest()
            val body = Json.parseToJsonElement(requireNotNull(request.body).utf8()).jsonObject
            assertEquals(JsonPrimitive("provider-custom"), body["reasoning_effort"])
            assertEquals(JsonPrimitive("pace-test"), body["model"])
            val tools = body["tools"]
            assertTrue(tools == null || tools == JsonNull || tools == JsonArray(emptyList()))
            assertEquals(1, body.getValue("messages").jsonArray.size)
        }
    }

    @Test
    fun connectionTestDistinguishesMissingUsageFromAFailedRequest() = runBlocking {
        withModelTransport { server, transport, credentials ->
            server.enqueue(finalReply())
            val result = transport.test(credentials)
            assertEquals(null, result.totalTokens)
            assertEquals(null, result.outputTokens)
            assertEquals(null, result.reasoningTokens)
            assertFalse(result.hasReasoningContent)

            server.enqueue(sse(
                frame("""{"reasoning_content":"先想一想。","content":""}""", null),
                frame("""{"content":"雨由水汽凝结形成。"}""", "stop"),
            ))
            val reasoning = transport.test(credentials)
            assertEquals(null, reasoning.reasoningTokens)
            assertTrue(reasoning.hasReasoningContent)

            server.enqueue(MockResponse.Builder().code(503).build())
            val failure = runCatching { transport.test(credentials) }.exceptionOrNull()
            assertTrue(failure is ModelFailure)
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun plainConversationEndsWithoutToolSubmission() = runBlocking {
        withHttps { server, runner, credentials ->
            server.enqueue(finalReply())
            val previews = mutableListOf<ReplyPreview>()
            val context = AgentContext(WorkspaceView(snapshot, date), date.atStartOfDay(ZoneId.of("UTC")), null, null, "")
            val turn = respond(runner, credentials, context, onPreview = { previews.add(it) })
            assertEquals("先整理已有材料。", turn.text)
            assertTrue(turn.proposals.isEmpty())
            assertEquals(ReplyActivity.Waiting, previews.first().activity)
            assertTrue(previews.all { it.reasoning.isEmpty() })
            assertEquals(ReplyActivity.Writing(turn.text), previews.last().activity)
            assertEquals(1, server.requestCount)
            val request = server.takeRequest()
            assertEquals("/v1/chat/completions", request.url.encodedPath)
            assertEquals("Bearer fake-key", request.headers["Authorization"])
            assertEquals("application/json", request.headers["Content-Type"]?.substringBefore(';'))
            val body = Json.parseToJsonElement(requireNotNull(request.body).utf8()).jsonObject
            assertFalse("reasoning_effort" in body)
            assertFalse("thinking" in body)
            val messages = body.getValue("messages").jsonArray
            val system = messages.first().jsonObject.getValue("content").jsonPrimitive.content
            assertFalse(system.contains("当前会话还有最近消息窗口之前的消息。"))
            assertFalse(system.contains("# 当前会话待确认"))
            assertFalse(system.contains("# 近期处理结果"))
        }
    }

    @Test
    fun systemPromptIncludesWorkspaceAndAvailableConversationContext() = runBlocking {
        withHttps { server, runner, credentials ->
            server.enqueue(finalReply())
            val context = AgentContext(WorkspaceView(snapshot, date), date.atStartOfDay(ZoneId.of("UTC")), task.id, null, "")
            val previous = MessageRow("previous", "session", "Assistant", "先整理本周数据。", 0, false, null, "Completed")
            val current = MessageRow("current", "session", "User", "按之前定的时间排。", 1, false, null, "Running")
            val pending = CardRow("pending", previous.id, task.id, task.title, date.toString(), "整理数据", "", "Pending")
            val accepted = pending.copy(id = "accepted", scope = "核对原始记录", status = "Accepted")
            val conversation = AgentConversationContext(
                recent = listOf(previous, current),
                pending = listOf(pending),
                hasEarlierMessages = true,
                decided = listOf(accepted),
            )
            runner.respond(credentials, current, context, conversation, { _, _ -> emptyList() }, {})

            val request = Json.parseToJsonElement(requireNotNull(server.takeRequest().body).utf8()).jsonObject
            val messages = request.getValue("messages").jsonArray.map { it.jsonObject }
            assertEquals(listOf("system", "assistant", "user"), messages.map { it.getValue("role").jsonPrimitive.content })
            val system = messages.first().getValue("content").jsonPrimitive.content
            assertTrue(system.contains("# 安排原则"))
            assertTrue(system.contains("# 正反案例"))
            assertTrue(system.contains("最近最多 ${AgentConversationContext.MessageLimit} 条消息"))
            assertTrue(system.contains("本轮设备本地时间 $date"))
            assertTrue(system.contains("当前会话还有最近消息窗口之前的消息。"))
            assertTrue(system.contains("# 当前会话待确认\n报告 (任务 report)\n整理数据"))
            assertTrue(system.contains("# 近期处理结果\n报告 · 已接受\n核对原始记录"))
            assertEquals(listOf(previous.text, current.text), messages.drop(1).map { it.getValue("content").jsonPrimitive.content })
        }
    }

    @Test
    fun fragmentedToolCallPreviewsOneCardForTaskAndItsNewStep() = runBlocking {
        withHttps { server, runner, credentials ->
            val actions = """[
                {"type":"adjustTask","taskId":"report","patch":{"expectedDate":"${date.plusDays(2)}"}},
                {"type":"split","taskId":"report","steps":[{"title":"列提纲","ref":"outline"}]},
                {"type":"adjustTask","taskId":"report","arrangements":[{"target":{"date":"$date","scope":"整理提纲"}}]}
            ]"""
            val args = """{"actions":$actions,"reason":"周末前推进"}"""
            server.enqueue(toolReply(args))
            server.enqueue(finalReply())
            val context = AgentContext(WorkspaceView(snapshot, date), date.atStartOfDay(ZoneId.of("UTC")), null, null, "")
            val turn = respond(runner, credentials, context)
            val card = turn.proposals.single().tasks.single()
            assertEquals(task.id, card.id)
            assertTrue(card.changes.contains("预计结束"))
            assertTrue(card.changes.contains("新增步骤 列提纲"))
            assertTrue(card.changes.contains("整理提纲"))
            server.takeRequest()
            val followup = Json.parseToJsonElement(requireNotNull(server.takeRequest().body).utf8()).jsonObject
            assertEquals(listOf(Json.parseToJsonElement(args)), toolArguments(followup))
            val receipt = latestToolReceipt(followup)
            assertEquals("pending_confirmation", receipt.getValue("status").jsonPrimitive.content)
            assertEquals(1, receipt.getValue("cards").jsonArray.size)
        }
    }

    @Test
    fun reminderToolReadsExceptionsAndConfirmsOnlyValidFutureChanges() = runBlocking {
        val original = task.copy(reminders = listOf(Reminder("r", date, java.time.LocalTime.NOON)))
        val data = snapshot.copy(tasks = listOf(original))
        var time = date.atTime(9, 0)
        val storage = InMemoryWorkspace(data)
        val workspace = Workspace(storage, { date }) { time }
        withHttps { server, runner, credentials ->
            val context = AgentContext(workspace.read(date), time.atZone(ZoneId.of("UTC")), null, null, "", notificationsAllowed = false)
            server.enqueue(toolReply("""{"from":"$date","to":"$date","status":"upcoming"}""", "listReminders"))
            server.enqueue(toolReply("""{"taskId":"report"}""", "getTask"))
            server.enqueue(toolReply("""{"actions":[
                {"type":"updateReminder","taskId":"report","reminderId":"r","time":"10:00"},
                {"type":"addReminder","taskId":"report","date":"$date","time":"15:00"}
            ],"reason":"改时"}"""))
            server.enqueue(finalReply())
            val proposed = respond(runner, credentials, context, "把报告提醒改到十点，再加下午三点").proposals.single()
            assertTrue(proposed.tasks.single().changes.contains("10:00"))
            assertTrue(server.takeRequest().body!!.utf8().contains("设备任务通知未开启"))
            val item = latestToolReceipt(server).getValue("reminders").jsonArray.single().jsonObject
            assertEquals("12:00", item.getValue("time").jsonPrimitive.content)
            val details = latestToolReceipt(server).getValue("task").jsonObject
            assertEquals("r", details.getValue("reminders").jsonArray.single().jsonObject.getValue("reminderId").jsonPrimitive.content)
            assertEquals(data, storage.readSnapshot())
            time = date.atTime(10, 1)
            assertEquals(TaskResult.Failed(TaskError.InvalidReminder), workspace.confirm(proposed.guard, proposed.tasks) { draft, today ->
                AgentCommands.apply(draft, proposed.actions, date, today, proposed.version.id)
            })
            assertEquals(data, storage.readSnapshot())
        }
    }

    @Test fun upgradeKeepsUnchangedTaskGuardAndInvalidatesAfterAddingReminder() {
        val v1 = "Task(id=report, title=报告, parentId=null, description=, importance=null, expectedStart=2026-12-03, " +
            "expectedEnd=2026-12-05, progress=0, version=0, showProgress=false, weight=null, repeatSchedule=null)\n"
        val guard = java.security.MessageDigest.getInstance("SHA-256").digest(v1.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        fun fingerprint(value: Task) = workspaceFingerprint(WorkspaceSnapshot(listOf(value)), listOf(value.id))
        assertEquals(guard, fingerprint(task))
        assertFalse(guard == fingerprint(task.copy(reminders = listOf(
            Reminder("r", date, java.time.LocalTime.NOON)))))
    }

    @Test fun singleDayReminderChangesAndTypeValidation() {
        val source = task.copy(repeatSchedule = RepeatSchedule(RepeatRule(RepeatFrequency.Daily), date),
            reminders = listOf(Reminder("r", null, java.time.LocalTime.NOON)))
        val draft = WorkspaceDraft(WorkspaceSnapshot(listOf(source)), date.atTime(9, 0))
        fun apply(actions: String) = AgentCommands.apply(draft, AgentCommands.decodeActions(actions), date, date)
        val result = apply("""[
            {"type":"removeReminder","taskId":"report","reminderId":"r","dueDate":"$date"},
            {"type":"updateReminder","taskId":"report","reminderId":"r","dueDate":"${date.plusDays(1)}","time":"13:00"}
        ]""").task("report")!!.reminders.single()
        assertEquals(null, result.timeOn(date))
        assertEquals("13:00", result.timeOn(date.plusDays(1)).toString())
        assertEquals("12:00", result.timeOn(date.plusDays(2)).toString())
        assertThrows(ModelFailure::class.java) { apply("""[{"type":"addReminder","taskId":"report","time":"25:00"}]""") }
        assertThrows(ModelFailure::class.java) { apply("""[{"type":"removeReminder","taskId":"report","reminderId":"r","dueDate":null}]""") }
    }

    @Test
    fun taskImportanceAndProgressVisibilityUseTheSamePreviewAndConfirmation() = runBlocking {
        withHttps { server, runner, credentials ->
            val original = snapshot.copy(tasks = listOf(task.copy(progress = 2)))
            val storage = InMemoryWorkspace(original) { date }
            val context = AgentContext(storage.operations.read(date), date.atStartOfDay(ZoneId.of("UTC")), null, null, "")
            server.enqueue(toolReply("""{"taskId":"report"}""", "getTask"))
            server.enqueue(toolReply("""{"actions":[
                {"type":"adjustTask","taskId":"report","patch":{"importance":"Normal","showProgress":true}},
                {"type":"createTask","title":"新报告","patch":{"importance":"High","showProgress":true}}
            ],"reason":"设置任务属性"}"""))
            server.enqueue(finalReply())
            val proposal = respond(runner, credentials, context, "把报告设为常规，开启进度条").proposals.single()
            val changes = proposal.tasks.associate { it.title to it.changes.lines() }
            assertEquals(listOf("重要性 未设置 → 常规", "开启显示进度"), changes["报告"])
            assertEquals(listOf("新建任务", "重要性 未设置 → 优先", "开启显示进度"), changes["新报告"])
            assertEquals(original, storage.readSnapshot())

            val initialRequest = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
            val tool = initialRequest.getValue("tools").jsonArray.map { it.jsonObject.getValue("function").jsonObject }
                .single { it.getValue("name").jsonPrimitive.content == "proposeChange" }
            assertTrue(tool.getValue("description").jsonPrimitive.content.contains("importance、showProgress"))
            val readTask = latestToolReceipt(server).getValue("task").jsonObject
            assertEquals(JsonPrimitive(false), readTask.getValue("showProgress"))
            assertEquals(JsonNull, readTask.getValue("importance"))

            assertEquals(TaskResult.Saved, storage.operations.confirm(proposal.guard, proposal.tasks) { draft, today ->
                AgentCommands.apply(draft, proposal.actions, proposal.date, today, proposal.version.id)
            })
            val updated = storage.readSnapshot().tasks.single { it.id == task.id }
            val created = storage.readSnapshot().tasks.single { it.id != task.id }
            assertEquals(Importance.Normal, updated.importance)
            assertEquals(2, updated.progress)
            assertTrue(updated.showProgress)
            assertEquals(Importance.High, created.importance)
            assertTrue(created.showProgress)

            val actions = AgentCommands.decodeActions("""[
                {"type":"adjustTask","taskId":"report","patch":{"importance":null}},
                {"type":"adjustTask","taskId":"report","patch":{"showProgress":false}}
            ]""".trimIndent())
            val cleared = AgentCommands.apply(WorkspaceDraft(storage.readSnapshot()), actions, date, date).task(task.id)!!
            assertEquals(null, cleared.importance)
            assertEquals(2, cleared.progress)
            assertFalse(cleared.showProgress)
        }
    }

    @Test
    fun toolErrorsCanBeCorrectedAndLookupOrderIsChosenByModel() = runBlocking {
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"query":"报"}""", "findTasks"))
            server.enqueue(toolReply("""{"actions":[{"type":"deleteTask","taskId":"missing"}],"reason":"整理"}"""))
            server.enqueue(toolReply("""{"taskId":"report"}""", "getTask"))
            server.enqueue(finalReply())
            val context = AgentContext(WorkspaceView(snapshot, date), date.atStartOfDay(ZoneId.of("UTC")), null, null, "")
            val turn = respond(runner, credentials, context)
            assertTrue(turn.proposals.isEmpty())
            val request = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
            val functions = request.getValue("tools").jsonArray
                .map { it.jsonObject.getValue("function").jsonObject }
                .associateBy { it.getValue("name").jsonPrimitive.content }
            val documentedTools = setOf("getTask", "listReminders", "listArrangements", "readConversation", "calculateCapacity", "proposeChange")
            assertEquals(documentedTools + "findTasks", functions.keys)
            for (name in documentedTools) {
                val function = functions.getValue(name)
                assertTrue(function.getValue("description").jsonPrimitive.content.contains("示例"))
                val properties = function.getValue("parameters").jsonObject.getValue("properties").jsonObject
                assertTrue(properties.values.all { it.jsonObject.getValue("description").jsonPrimitive.content.isNotBlank() })
            }
            assertEquals("report", latestToolReceipt(server).getValue("matches").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)
            assertEquals("false", latestToolReceipt(server).getValue("ok").jsonPrimitive.content)
            assertEquals("报告", latestToolReceipt(server).getValue("task").jsonObject.getValue("title").jsonPrimitive.content)
        }
    }

    @Test
    fun multipleRootsInOneCallArePreviewedTogetherAndRevalidated() = runBlocking {
        val actions = AgentCommands.decodeActions("""[
            {"type":"createTask","title":"数据整理","ref":"data"},
            {"type":"adjustTask","taskId":"data","arrangements":[{"target":{"date":"$date","scope":"核对数据"}}]},
            {"type":"deleteTask","taskId":"report","includeChildren":true}
        ]""")
        val child = Task("old", "旧步骤", parentId = task.id)
        val original = snapshot.copy(tasks = listOf(task, child))
        val proposed = AgentChangeProposal.preview(
            WorkspaceView(original, date), actions, ProposalVersion("group", "v1"), null, "重新安排",
        )
        assertEquals(setOf("报告", "数据整理"), proposed.tasks.map { it.title }.toSet())
        assertTrue(proposed.tasks.first { it.id == task.id }.changes.contains("删除步骤 旧步骤"))
        val changed = original.copy(tasks = listOf(task, child.copy(description = "用户正在做")))
        val conflict = InMemoryWorkspace(changed) { date }
        val savedWorkspace = InMemoryWorkspace(original) { date }
        for ((storage, expected) in listOf(conflict to TaskResult.Failed(TaskError.Changed), savedWorkspace to TaskResult.Saved)) {
            val result = storage.operations.confirm(proposed.guard, proposed.tasks) { draft, today ->
                AgentCommands.apply(draft, actions, date, today, proposed.version.id)
            }
            assertEquals(expected, result)
        }
        val saved = savedWorkspace.readSnapshot()
        assertEquals("数据整理", saved.tasks.single().title)
        assertEquals("核对数据", saved.arrangements.single().scope)
    }

    @Test
    fun toolBatchRunsInOrderAndRetryResendsItsReceipts() = runBlocking {
        withHttps { server, runner, credentials ->
            val effort = "provider-custom"
            val configured = credentials.copy(settings = credentials.settings.copy(reasoningEffort = effort))
            val proposalArgs = JsonPrimitive("""{"actions":[$proposal],"reason":"整理报告"}""")
            val taskArgs = JsonPrimitive("""{"taskId":"report"}""")
            server.enqueue(sse(
                frame("""{"reasoning_content":"先核对","content":""}""", null),
                frame("""{"reasoning_content":" ","reasoning":" "}""", null),
                frame("""{"reasoning":"现有安排。"}""", null),
                frame(
                """
                {"content":"正在核对","tool_calls":[
                  {"index":0,"id":"proposal","type":"function","function":{"name":"proposeChange","arguments":$proposalArgs}},
                  {"index":1,"id":"task","type":"function","function":{"name":"getTask","arguments":$taskArgs}}
                ]}
                """.trimIndent(), "tool_calls",
            )))
            server.enqueue(MockResponse.Builder().setHeader("Content-Type", "text/event-stream")
                .body("data: ${frame("""{"reasoning_content":"本次连接中断"}""", null)}\n\n").build())
            server.enqueue(sse(
                frame("""{"reasoning":"现在整理。"}""", null),
                frame("""{"content":"先整理已有材料。"}""", "stop"),
            ))

            val context = AgentContext(WorkspaceView(snapshot, date), date.atStartOfDay(ZoneId.of("UTC")), null, null, "")
            val previews = mutableListOf<ReplyPreview>()
            val turn = respond(runner, configured, context, onPreview = { previews.add(it) })

            assertEquals("先整理已有材料。", turn.text)
            val firstReasoning = "先核对 现有安排。"
            assertTrue(ReplyPreview(ReplyActivity.Thinking, "先核对") in previews)
            assertTrue(ReplyPreview(ReplyActivity.UsingTools, firstReasoning) in previews)
            assertTrue(previews.any { it.reasoning.contains("本次连接中断") })
            assertEquals(ReplyPreview(ReplyActivity.Retrying(1), firstReasoning),
                previews.single { it.activity is ReplyActivity.Retrying })
            assertEquals(ReplyPreview(ReplyActivity.Writing(turn.text), "$firstReasoning\n\n现在整理。"), previews.last())
            val proposalVersion = turn.proposals.single().version
            assertEquals(3, server.requestCount)
            val initial = Json.parseToJsonElement(requireNotNull(server.takeRequest().body).utf8()).jsonObject
            assertEquals(JsonPrimitive(effort), initial["reasoning_effort"])
            assertFalse("thinking" in initial)
            val firstFollowup = requireNotNull(server.takeRequest().body).utf8()
            val retriedFollowup = requireNotNull(server.takeRequest().body).utf8()
            assertEquals(firstFollowup, retriedFollowup)
            assertFalse(firstReasoning in firstFollowup)
            val followup = Json.parseToJsonElement(retriedFollowup).jsonObject
            assertEquals(listOf(proposalArgs, taskArgs).map { Json.parseToJsonElement(it.content) }, toolArguments(followup))
            assertEquals(JsonPrimitive(effort), followup["reasoning_effort"])
            assertFalse("thinking" in followup)
            val receipts = followup.getValue("messages").jsonArray
                .map { it.jsonObject }.filter { it.getValue("role").jsonPrimitive.content == "tool" }
            assertEquals(listOf("proposal", "task"), receipts.map { it.getValue("tool_call_id").jsonPrimitive.content })
            val lookup = Json.parseToJsonElement(receipts.last().getValue("content").jsonPrimitive.content).jsonObject
            val pending = lookup.getValue("pendingGroups").jsonArray.single().jsonObject
            assertEquals(proposalVersion.id, pending.getValue("groupId").jsonPrimitive.content)
        }
    }

    @Test
    fun truncatedReplyCannotPublishAPreparedProposal() = runBlocking {
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"actions":[$proposal],"reason":"先整理"}"""))
            server.enqueue(sse(frame("""{"content":"还没说完"}""", "length")))
            val failure = runCatching {
                respond(runner, credentials, AgentContext(WorkspaceView(snapshot, date), date.atStartOfDay(ZoneId.of("UTC")), null, null, ""))
            }.exceptionOrNull()
            assertTrue(failure is ModelFailure && !failure.retryable)
            assertEquals(2, server.requestCount)
        }
    }

    private suspend fun withHttps(
        block: suspend (MockWebServer, AgentRuntime, ModelCredentials) -> Unit,
    ) = withModelTransport { server, transport, credentials ->
        block(server, AgentRuntime(transport), credentials)
    }

    private suspend fun withModelTransport(
        block: suspend (MockWebServer, KoogModelTransport, ModelCredentials) -> Unit,
    ) {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory())
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val url = server.url("/v1").newBuilder().host("127.0.0.1").build().toString()
            val credentials = ModelCredentials(ModelSettings(url, "pace-test", true), "fake-key")
            block(server, KoogModelTransport(client), credentials)
        }
    }

    private suspend fun respond(
        runner: AgentRuntime, credentials: ModelCredentials,
        context: AgentContext,
        text: String = "帮我优化今天的安排",
        onPreview: (ReplyPreview) -> Unit = {},
    ): PreparedTurn {
        val message = MessageRow("run", "session", "User", text, 0, false, null, "Running")
        return runner.respond(credentials, message, context,
            AgentConversationContext(recent = listOf(message)), { _, _ -> emptyList() }, onPreview)
    }

    private fun toolArguments(request: JsonObject) = request.getValue("messages").jsonArray
        .flatMap { it.jsonObject["tool_calls"]?.jsonArray.orEmpty() }
        .map { call ->
            val args = call.jsonObject.getValue("function").jsonObject.getValue("arguments").jsonPrimitive
            assertTrue(args.isString)
            Json.parseToJsonElement(args.content)
        }

    private fun latestToolReceipt(server: MockWebServer) =
        latestToolReceipt(Json.parseToJsonElement(requireNotNull(server.takeRequest().body).utf8()).jsonObject)

    private fun latestToolReceipt(request: JsonObject): JsonObject {
        val receipt = request.getValue("messages").jsonArray.last().jsonObject
        return Json.parseToJsonElement(receipt.getValue("content").jsonPrimitive.content).jsonObject
    }

    private fun finalReply() = sse(frame("""{"content":"先整理已有材料。"}""", "stop"))

    private fun toolReply(arguments: String, name: String = "proposeChange"): MockResponse {
        val fragments = listOf(arguments.take(45), arguments.drop(45))
        val frames = fragments.mapIndexed { index, content ->
            val prefix = if (index == 0) ""","id":"call_1","type":"function"""" else ""
            val toolName = if (index == 0) """"name":"$name",""" else ""
            frame(
                """{"content":"","tool_calls":[{"index":0$prefix,"function":{$toolName"arguments":${kotlinx.serialization.json.JsonPrimitive(content)}}}]}""",
                if (index == fragments.lastIndex) "tool_calls" else null,
            )
        }
        return sse(*frames.toTypedArray())
    }

    private fun frame(delta: String, finishReason: String?) =
        """{"id":"test-stream","created":1760000000,"model":"pace-test","object":"chat.completion.chunk",
            "choices":[{"index":0,"delta":$delta,"finish_reason":${kotlinx.serialization.json.JsonPrimitive(finishReason)}}]}"""
            .replace("\n", "")

    private fun sse(vararg frames: String) = MockResponse.Builder()
        .setHeader("Content-Type", "text/event-stream")
        .body(frames.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")
        .build()
}
