package com.pace.app

import com.pace.app.agent.AgentCommands
import com.pace.app.agent.AgentConversationContext
import com.pace.app.agent.AgentContext
import com.pace.app.agent.AgentToolRunner
import com.pace.app.agent.ModelFailure
import com.pace.app.agent.KoogModelTransport
import com.pace.app.data.MessageRow
import com.pace.app.data.ModelCredentials
import com.pace.app.data.ModelSettings
import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.domain.Arrangement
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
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
    fun stepsCannotHaveTheirOwnSteps() {
        val step = Task("step", "核对资料", parentId = task.id)
        val base = snapshot.copy(tasks = listOf(task, step))
        val actions = AgentCommands.decodeActions("""
            [{"type":"split","taskId":"step","steps":[{"title":"核对来源"}]}]
        """.trimIndent())
        val failure = assertThrows(InvalidTask::class.java) {
            AgentCommands.apply(base, actions, date, date)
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
            "patch" to """{"type":"adjustTask","taskId":"report","patch":[],"arrangements":[{"fromDate":"$date","target":null}]}""",
            "scope" to """{"type":"adjustTask","taskId":"report","arrangements":[{"target":{"date":"${date.plusDays(1)}","scope":false}}]}""",
            "rule" to """{"type":"createTask","title":"复习","rule":"daily"}""",
            "weekdays" to """{"type":"updateRecurrence","taskId":"routine","rule":{"frequency":"weekly","weekdays":["1"]}}""",
            "includeChildren" to """{"type":"deleteTask","taskId":"routine","includeChildren":"true"}""",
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
            [{"type":"adjustTask","taskId":"routine","arrangements":[{"fromDate":"$date","target":null}]}]
        """.trimIndent())
        assertThrows(ModelFailure::class.java) { AgentCommands.apply(original, cancelArrangement, date, date) }

        val skip = AgentCommands.decodeActions("""
            [{"type":"skipOccurrence","taskId":"routine","dueDate":"$date"}]
        """.trimIndent())
        val skipped = AgentCommands.apply(original, skip, date, date)
        assertEquals(listOf(entry), skipped.arrangements)
        assertEquals(listOf(progress.copy(skipped = true)), skipped.repeatEvents)
        assertTrue(RepeatPlan(skipped.tasks, skipped.repeatEvents, skipped.arrangements, date).displayedArrangements().isEmpty())

        val restore = AgentCommands.decodeActions("""
            [{"type":"restoreOccurrence","taskId":"routine","dueDate":"$date"}]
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
                [{"type":"adjustTask","taskId":"$id","patch":{"expectedDate":"${date.plusDays(2)}"}}]
            """.trimIndent())
            assertThrows(ModelFailure::class.java) { AgentCommands.apply(original, adjust, date, date) }
        }
        val create = AgentCommands.decodeActions("""
            [{"type":"createTask","title":"复习","rule":{"frequency":"daily"},
              "patch":{"startDate":"${date.plusDays(1)}"}}]
        """.trimIndent())
        assertThrows(ModelFailure::class.java) { AgentCommands.apply(original, create, date, date) }
    }


    @Test
    fun plainConversationEndsWithoutToolSubmission() = runBlocking {
        withHttps { server, runner, credentials ->
            server.enqueue(finalReply())
            val turn = respond(runner, credentials, snapshot, AgentContext(snapshot, date.atStartOfDay(ZoneId.of("UTC")), null, null, ""))
            assertEquals("先整理已有材料。", turn.text)
            assertTrue(turn.proposals.isEmpty())
            assertEquals(1, server.requestCount)
            val request = server.takeRequest()
            assertEquals("/v1/chat/completions", request.url.encodedPath)
            assertEquals("Bearer fake-key", request.headers["Authorization"])
            assertEquals("application/json; charset=utf-8", request.headers["Content-Type"])
        }
    }

    @Test
    fun fragmentedToolCallPreviewsOneCardForTaskAndItsNewStep() = runBlocking {
        withHttps { server, runner, credentials ->
            val actions = """[
                {"type":"adjustTask","taskId":"report","patch":{"expectedDate":"${date.plusDays(2)}"}},
                {"type":"split","taskId":"report","steps":[{"title":"列提纲","ref":"outline"}]},
                {"type":"adjustTask","taskId":"outline","arrangements":[{"target":{"date":"$date","scope":"整理提纲"}}]}
            ]"""
            server.enqueue(toolReply("""{"actions":$actions,"reason":"周末前推进"}"""))
            server.enqueue(finalReply())
            val context = AgentContext(snapshot, date.atStartOfDay(ZoneId.of("UTC")), null, null, "")
            val turn = respond(runner, credentials, snapshot, context)
            val card = turn.proposals.single().tasks.single()
            assertEquals(task.id, card.id)
            assertTrue(card.changes.contains("预计结束"))
            assertTrue(card.changes.contains("新增步骤 列提纲"))
            assertTrue(card.changes.contains("整理提纲"))
            server.takeRequest()
            val receipt = latestToolReceipt(server)
            assertEquals("pending_confirmation", receipt.getValue("status").jsonPrimitive.content)
            assertEquals(1, receipt.getValue("cards").jsonArray.size)
        }
    }

    @Test
    fun toolErrorsCanBeCorrectedAndLookupOrderIsChosenByModel() = runBlocking {
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"query":"报"}""", "findTasks"))
            server.enqueue(toolReply("""{"actions":[{"type":"deleteTask","taskId":"missing"}],"reason":"整理"}"""))
            server.enqueue(toolReply("""{"taskId":"report"}""", "getTask"))
            server.enqueue(finalReply())
            val context = AgentContext(snapshot, date.atStartOfDay(ZoneId.of("UTC")), null, null, "")
            val turn = respond(runner, credentials, snapshot, context)
            assertTrue(turn.proposals.isEmpty())
            server.takeRequest()
            assertEquals("report", latestToolReceipt(server).getValue("matches").jsonArray.single().jsonObject.getValue("id").jsonPrimitive.content)
            assertEquals("false", latestToolReceipt(server).getValue("ok").jsonPrimitive.content)
            assertEquals("报告", latestToolReceipt(server).getValue("task").jsonObject.getValue("title").jsonPrimitive.content)
        }
    }

    @Test
    fun multipleRootsInOneCallArePreviewedTogetherAndRevalidated() {
        val actions = AgentCommands.decodeActions("""[
            {"type":"createTask","title":"数据整理","ref":"data"},
            {"type":"adjustTask","taskId":"data","arrangements":[{"target":{"date":"$date","scope":"核对数据"}}]},
            {"type":"deleteTask","taskId":"report","includeChildren":true}
        ]""")
        val child = Task("old", "旧步骤", parentId = task.id)
        val original = snapshot.copy(tasks = listOf(task, child))
        val proposed = com.pace.app.agent.AgentChangeProposal.preview(
            original, date, actions, com.pace.app.agent.ProposalVersion("group", "v1"), null, "重新安排",
        )
        assertEquals(setOf("报告", "数据整理"), proposed.tasks.map { it.title }.toSet())
        assertTrue(proposed.tasks.first { it.id == task.id }.changes.contains("删除步骤 旧步骤"))
        val changed = original.copy(tasks = listOf(task, child.copy(description = "用户正在做")))
        val conflict = assertThrows(InvalidTask::class.java) {
            com.pace.app.agent.AgentChangeProposal.applyConfirmed(
                changed, date, date, actions, proposed.version.id, proposed.guard, proposed.tasks,
            )
        }
        assertEquals(TaskError.Changed, conflict.error)
        val saved = com.pace.app.agent.AgentChangeProposal.applyConfirmed(
            original, date, date, actions, proposed.version.id, proposed.guard, proposed.tasks,
        )
        assertEquals("数据整理", saved.tasks.single().title)
        assertEquals("核对数据", saved.arrangements.single().scope)
    }

    @Test
    fun truncatedReplyCannotPublishAPreparedProposal() = runBlocking {
        withHttps { server, runner, credentials ->
            server.enqueue(toolReply("""{"actions":[$proposal],"reason":"先整理"}"""))
            server.enqueue(sse(frame("""{"content":"还没说完"}""", "length")))
            val failure = runCatching {
                respond(runner, credentials, snapshot, AgentContext(snapshot, date.atStartOfDay(ZoneId.of("UTC")), null, null, ""))
            }.exceptionOrNull()
            assertTrue(failure is ModelFailure && !failure.retryable)
            assertEquals(2, server.requestCount)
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
            server.useHttps(serverTls.sslSocketFactory())
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val url = server.url("/v1").newBuilder().host("127.0.0.1").build().toString()
            val credentials = ModelCredentials(ModelSettings(url, "pace-test", true), "fake-key")
            block(server, AgentToolRunner(KoogModelTransport(client)), credentials)
        }
    }

    private suspend fun respond(
        runner: AgentToolRunner, credentials: ModelCredentials, snapshot: WorkspaceSnapshot,
        context: AgentContext,
        text: String = "帮我优化今天的安排",
    ): com.pace.app.agent.PreparedTurn {
        val message = MessageRow("run", "session", "User", text, 0, false, null, "Running")
        return runner.respond(credentials, message, snapshot, context,
            AgentConversationContext(recent = listOf(message)), { _, _ -> emptyList() }, {})
    }

    private fun latestToolReceipt(server: MockWebServer): JsonObject {
        val request = Json.parseToJsonElement(requireNotNull(server.takeRequest().body).utf8()).jsonObject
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
