package com.pace.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.agent.ProposalVersion
import com.pace.app.data.CardRow
import com.pace.app.data.AdjustmentGroupsMigration
import com.pace.app.data.ParentArrangementsMigration
import com.pace.app.agent.AgentCoordinator
import com.pace.app.agent.AgentExecutionMode
import com.pace.app.agent.confirmAgentProposal
import com.pace.app.agent.CardStatus
import com.pace.app.agent.AgentRuntime
import com.pace.app.agent.FakeModelTransport
import com.pace.app.agent.KoogModelTransport
import com.pace.app.agent.ReplyActivity
import com.pace.app.agent.RequestState
import com.pace.app.data.ModelSettingsStore
import com.pace.app.data.PaceDatabase
import com.pace.app.data.RoomChatStore
import com.pace.app.data.RoomWorkspace
import com.pace.app.data.ThemeMode
import com.pace.app.domain.Workspace
import com.pace.app.domain.TodayAction
import com.pace.app.data.WorkbenchPreferences
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskReference
import com.pace.app.domain.TaskResult
import com.pace.app.domain.WorkspaceCalendar
import com.pace.app.ui.AgentSheet
import com.pace.app.ui.PaceTheme
import java.net.InetAddress
import java.net.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AgentRecoveryTest {
    @Volatile private var localZone: ZoneId = ZoneOffset.UTC
    private var calendar = WorkspaceCalendar(
        Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneOffset.UTC),
    ) { localZone }
    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val databaseName = "test-workspace-${UUID.randomUUID()}.db"
    private val workbenchName = "test-workbench-${UUID.randomUUID()}"
    private val modelName = "test-model-${UUID.randomUUID()}"
    private lateinit var context: Context
    private lateinit var database: PaceDatabase
    private lateinit var workspaceScope: CoroutineScope
    private lateinit var storage: RoomWorkspace
    private lateinit var workspace: Workspace
    private lateinit var chats: RoomChatStore
    private lateinit var workbench: WorkbenchPreferences
    private lateinit var settings: ModelSettingsStore
    private lateinit var server: MockWebServer
    private lateinit var tools: AgentRuntime
    private lateinit var client: OkHttpClient

    @Before
    fun setUp() = runBlocking {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        openDatabase()
        workbench = WorkbenchPreferences(context.getSharedPreferences(workbenchName, Context.MODE_PRIVATE)) {}
        settings = ModelSettingsStore(context.getSharedPreferences(modelName, Context.MODE_PRIVATE))

        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply {
            useHttps(serverTls.sslSocketFactory())
            start(InetAddress.getByName("127.0.0.1"), 0)
        }
        client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .retryOnConnectionFailure(false)
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        tools = AgentRuntime(KoogModelTransport(client))
        val address = "https://127.0.0.1:${server.port}/v1"
        assertNull(settings.save(address, "pace-test", "test-key"))
    }

    @After
    fun tearDown() = runBlocking {
        coordinatorScope.coroutineContext[Job]?.cancelAndJoin()
        if (::workspaceScope.isInitialized) workspaceScope.coroutineContext[Job]?.cancelAndJoin()
        if (::client.isInitialized) client.connectionPool.evictAll()
        if (::server.isInitialized) server.close()
        if (::database.isInitialized) database.close()
        if (::context.isInitialized) {
            context.deleteDatabase(databaseName)
            context.deleteSharedPreferences(workbenchName)
            context.deleteSharedPreferences(modelName)
        }
        Unit
    }

    @Test
    fun connectionTestCredentialsUseTheDraftWithoutSavingIt() = runBlocking {
        val saved = settings.settings.value
        val sameAddress = settings.draftCredentials(saved.address, "draft-model", "", " high ")
        assertEquals("test-key", sameAddress.key)
        assertEquals("draft-model", sameAddress.settings.model)
        assertEquals("high", sameAddress.settings.reasoningEffort)

        val nextAddress = "https://example.invalid/v1"
        val missingKey = runCatching { settings.draftCredentials(nextAddress, "draft-model", "", "") }
        assertEquals("请填写此地址对应的 API Key", missingKey.exceptionOrNull()?.message)
        val newAddress = settings.draftCredentials(nextAddress, "draft-model", "draft-key", "")
        assertEquals("draft-key", newAddress.key)
        assertNull(newAddress.settings.reasoningEffort)
        assertEquals(saved, settings.settings.value)
        val reloaded = ModelSettingsStore(context.getSharedPreferences(modelName, Context.MODE_PRIVATE))
        assertEquals(saved, reloaded.settings.value)
        assertEquals("test-key", reloaded.credentials()?.key)
    }

    @Test
    fun reasoningEffortSurvivesModelAndAddressChangesAndCanBeCleared() = runBlocking {
        val address = settings.settings.value.address
        assertNull(settings.settings.value.reasoningEffort)
        assertNull(settings.save(address, "pace-test", "", reasoningEffort = "  none  "))
        assertEquals("none", settings.credentials()?.settings?.reasoningEffort)
        assertNull(settings.save(address, "another-model", ""))
        val nextAddress = "https://example.invalid/v1"
        assertNull(settings.save(nextAddress, "another-model", "test-replacement-key"))

        val reloaded = ModelSettingsStore(context.getSharedPreferences(modelName, Context.MODE_PRIVATE))
        assertEquals("none", reloaded.credentials()?.settings?.reasoningEffort)
        assertNull(reloaded.save(nextAddress, "another-model", "", reasoningEffort = "   "))
        assertNull(reloaded.credentials()?.settings?.reasoningEffort)

        assertNull(reloaded.save(nextAddress, "another-model", "", reasoningEffort = "custom"))
        assertTrue(reloaded.clear())
        assertNull(reloaded.settings.value.reasoningEffort)
    }

    @Test
    fun damagedKeyRequiresReplacementBeforeSavingAndRetrying() = runBlocking {
        val address = settings.settings.value.address
        assertEquals("请填写此地址对应的 API Key", settings.save("https://example.invalid/v1", "different", ""))
        assertNull(settings.save(address, "same-service", ""))
        assertEquals("test-key", settings.credentials()?.key)

        val preferences = context.getSharedPreferences(modelName, Context.MODE_PRIVATE)
        val ciphertext = Base64.decode(requireNotNull(preferences.getString("ciphertext", null)), Base64.NO_WRAP)
        ciphertext[ciphertext.lastIndex] = (ciphertext.last().toInt() xor 1).toByte()
        assertTrue(preferences.edit().putString("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP)).commit())
        settings = ModelSettingsStore(preferences)

        assertEquals("已保存的 API Key 无法读取，请重新填写", settings.save(address, "unsaved-model", ""))
        assertEquals("same-service", ModelSettingsStore(preferences).settings.value.model)
        assertNull(settings.credentials())
        val agent = newCoordinator()
        val session = readySession(agent)
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        idle(agent)
        val failed = chats.recentMessages(session).single()
        assertEquals(RequestState.Failed.name, failed.state)
        assertEquals("无法读取模型配置，请重新保存 API Key", failed.error)
        assertEquals(0, server.requestCount)
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(null, "本机任务", "", null, null, null, emptyList())))

        assertNull(settings.save(address, "repaired-model", "test-replacement-key"))
        server.enqueue(prepareCreation())
        server.enqueue(stream(frame("已添加写报告", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(failed)) }
        idle(agent)

        assertEquals(RequestState.Completed.name, chats.recentMessages(session).first().state)
        assertEquals(listOf("本机任务"), storage.readSnapshot().tasks.map { it.title })
        val card = chats.cards(session).first().single()
        chats.decideGroup(card.version(), true, workspace::confirmAgentProposal)
        assertEquals(setOf("本机任务", "写报告"), storage.readSnapshot().tasks.map { it.title }.toSet())
        assertEquals(2, server.requestCount)
        repeat(2) {
            val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("Bearer test-replacement-key", request.headers["Authorization"])
            val payload = Json.parseToJsonElement(requireNotNull(request.body).utf8()).jsonObject
            assertEquals("repaired-model", payload.getValue("model").jsonPrimitive.content)
        }
    }

    @Test
    fun immediateCancellationKeepsTheRequestAndTheNextDraft() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        withContext(Dispatchers.Main.immediate) {
            agent.saveDraft(session, "创建任务写报告")
            assertTrue(agent.send("创建任务写报告"))
            assertEquals(session, agent.running.value?.sessionId)
            assertFalse(agent.send("第二轮"))
            agent.deleteSession(session)
            assertNotNull(agent.error.value)
            agent.cancel()
            agent.saveDraft(session, "下一轮的草稿")
        }
        idle(agent)

        val request = chats.recentMessages(session).single()
        assertEquals("创建任务写报告", request.text)
        assertEquals(RequestState.Cancelled.name, request.state)
        assertEquals(0, server.requestCount)
        withTimeout(WAIT) {
            chats.sessions.first { rows -> rows.any { it.id == session && it.draft == "下一轮的草稿" } }
        }
        assertTrue(database.taskDao().readWorkspace().isEmpty())
    }

    @Test
    fun switchingSessionsKeepsDraftsVisibleWhileRoomWritesAreQueued() = runBlocking {
        val agent = newCoordinator()
        val original = readySession(agent)
        val other = chats.newSession().id
        withTimeout(WAIT) { agent.sessions.first { rows -> rows.any { it.id == other } } }
        val transactionStarted = CompletableDeferred<Unit>()
        val releaseWriter = CompletableDeferred<Unit>()
        val writer = launch {
            database.withTransaction {
                transactionStarted.complete(Unit)
                releaseWriter.await()
            }
        }
        try {
            withTimeout(WAIT) { transactionStarted.await() }
            withContext(Dispatchers.Main.immediate) {
                agent.saveDraft(original, "正在编辑的报告")
                agent.select(other)
                agent.saveDraft(other, "单独的备忘")
                agent.select(original)
                val drafts = agent.sessions.value.associate { it.id to it.draft }
                assertEquals("正在编辑的报告", drafts[original])
                assertEquals("单独的备忘", drafts[other])
                assertTrue(agent.send("正在编辑的报告"))
                assertEquals("", agent.sessions.value.single { it.id == original }.draft)
                agent.cancel()
                agent.saveDraft(original, "下一轮的报告草稿")
            }
        } finally {
            releaseWriter.complete(Unit)
            writer.join()
        }
        idle(agent)
        withTimeout(WAIT) {
            chats.sessions.first { rows ->
                rows.any { it.id == original && it.draft == "下一轮的报告草稿" } &&
                    rows.any { it.id == other && it.draft == "单独的备忘" }
            }
        }
        val request = chats.recentMessages(original).single()
        assertEquals("正在编辑的报告", request.text)
        assertEquals(RequestState.Cancelled.name, request.state)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aFailedMessageInsertRestoresTheUnsentDraft() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        val draft = "等待发送的报告"
        withContext(Dispatchers.Main.immediate) { agent.saveDraft(session, draft) }
        withTimeout(WAIT) { chats.sessions.first { rows -> rows.any { it.id == session && it.draft == draft } } }
        database.withTransaction {
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_test_message BEFORE INSERT ON chat_messages " +
                    "BEGIN SELECT RAISE(ABORT, 'test insert failure'); END",
            )
        }

        withContext(Dispatchers.Main.immediate) {
            assertTrue(agent.send(draft))
            assertEquals("", agent.sessions.value.single().draft)
        }
        idle(agent)

        assertEquals("本机会话保存失败", agent.error.value)
        assertEquals(draft, agent.sessions.value.single().draft)
        assertEquals(draft, database.chatDao().session(session)?.draft)
        assertTrue(chats.recentMessages(session).isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aPendingSessionDeletionRejectsSendingBeforeTheDraftCanBeCleared() = runBlocking {
        val agent = newCoordinator()
        val removing = readySession(agent)
        val remaining = chats.newSession().id
        chats.saveDraft(remaining, "剩余会话的草稿")
        val transactionStarted = CompletableDeferred<Unit>()
        val allowDeletion = CompletableDeferred<Unit>()
        val blockedWriter = launch {
            database.withTransaction {
                transactionStarted.complete(Unit)
                allowDeletion.await()
            }
        }
        try {
            withTimeout(WAIT) { transactionStarted.await() }
            withContext(Dispatchers.Main.immediate) {
                agent.deleteSession(removing)
                assertFalse(agent.send("不应进入正在删除的会话"))
                assertNull(agent.running.value)
            }
        } finally {
            allowDeletion.complete(Unit)
            blockedWriter.join()
        }
        withTimeout(WAIT) { agent.activeSessionId.first { it == remaining } }
        assertNull(database.chatDao().session(removing))
        assertEquals("剩余会话的草稿", database.chatDao().session(remaining)?.draft)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun interruptedStreamAndRecoverableErrorsUseOnlyThreeAutomaticRetries() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        server.enqueue(prepareCreation())
        server.enqueue(stream(frame("这一段没有生成完整")))
        repeat(3) { server.enqueue(MockResponse.Builder().code(503).build()) }
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        idle(agent)

        val failed = chats.recentMessages(session).single()
        assertEquals(RequestState.Failed.name, failed.state)
        assertTrue(failed.error.orEmpty().contains("HTTP 503"))
        assertEquals(5, server.requestCount)
        assertTrue(database.taskDao().readWorkspace().isEmpty())
        assertTrue(chats.cards(session).first().isEmpty())

        server.enqueue(MockResponse.Builder().code(401).body("sensitive remote diagnostic").build())
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(failed)) }
        idle(agent)
        val rejected = chats.recentMessages(session).single()
        assertEquals(failed.id, rejected.id)
        assertEquals(RequestState.Failed.name, rejected.state)
        assertEquals("模型服务鉴权失败，请检查配置", rejected.error)
        assertEquals(6, server.requestCount)
    }

    @Test
    fun exhaustedServiceQuotaIsReportedWithoutRetryingOrSavingBusinessChanges() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        val responseBodies = listOf(
            403 to """{"code":"insufficient_quota","message":"provider diagnostic"}""",
            429 to """{"error":{"code":"insufficient_quota","message":"provider diagnostic"}}""",
        )
        for ((status, payload) in responseBodies) {
            server.enqueue(MockResponse.Builder().code(status).setHeader("Content-Type", "application/json").body(payload).build())
        }
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        idle(agent)
        val first = chats.recentMessages(session).single()
        assertEquals(RequestState.Failed.name, first.state)
        assertTrue(first.error.orEmpty().contains("模型服务额度不足"))
        assertEquals(1, server.requestCount)

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(first)) }
        idle(agent)
        val second = chats.recentMessages(session).single()
        assertEquals(first.id, second.id)
        assertTrue(second.error.orEmpty().contains("模型服务额度不足"))
        assertEquals(2, server.requestCount)
        assertTrue(storage.readSnapshot().tasks.isEmpty())
        assertTrue(chats.cards(session).first().isEmpty())
    }

    @Test
    fun startupRecoversInterruptedJournalAndRejectsRetryAfterNewerMessage() = runBlocking {
        val session = chats.newSession()
        val old = requireNotNull(chats.beginTurn(session.id, "第一轮", false, null))
        chats.endTurn(old, RequestState.Failed)
        val interrupted = requireNotNull(chats.beginTurn(session.id, "断电前的请求", false, null))
        chats.saveDraft(session.id, "尚未发送的文字")
        workbench.rememberSession(session.id)
        workspaceScope.coroutineContext[Job]?.cancelAndJoin()
        database.close()
        openDatabase()

        val agent = newCoordinator()
        assertEquals(session.id, readySession(agent))
        val recovered = chats.recentMessages(session.id).last()
        assertEquals(interrupted.id, recovered.id)
        assertEquals(RequestState.Failed.name, recovered.state)
        assertEquals("上次生成已中断，可以重试", recovered.error)
        assertEquals("尚未发送的文字", chats.sessions.first().single().draft)
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(old)) }
        idle(agent)
        assertNotNull(agent.error.value)
        assertEquals(listOf(old.id, interrupted.id), chats.recentMessages(session.id).map { it.id })
        assertEquals(0, server.requestCount)
    }

    @Test
    fun optimizeKeepsDraftAndOnlySendsWhenTodayHasWork() = runBlocking {
        val today = calendar.today()
        val edit = TaskEdit(null, "整理演示资料", "", null, today.minusDays(1), today.plusDays(1), emptyList())
        assertEquals(TaskResult.Saved, workspace.editTask(edit))
        val task = storage.readSnapshot().tasks.single { it.id == edit.newTaskId }
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(TaskReference(task.id, task.version), true))
        val agent = newCoordinator()
        val session = readySession(agent)
        val draft = "继续写我的草稿"
        chats.saveDraft(session, draft)

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("", optimize = true)) }
        idle(agent)
        assertEquals("今天没有待推进的安排或符合日期的近期任务", agent.error.value)
        assertEquals(0, server.requestCount)
        assertTrue(chats.recentMessages(session).isEmpty())
        assertEquals(draft, chats.sessions.first().single { it.id == session }.draft)

        val completed = storage.readSnapshot().tasks.single { it.id == task.id }
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(TaskReference(completed.id, completed.version), false))
        server.enqueue(stream(frame("今天可以先整理演示资料。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("", optimize = true)) }
        idle(agent)
        val sent = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        val payload = requireNotNull(sent.body).utf8()
        assertTrue(payload.contains("整理演示资料"))
        assertEquals("帮我优化今天的安排", chats.recentMessages(session).first().text)
        assertEquals(RequestState.Completed.name, chats.recentMessages(session).last().state)
        assertEquals(draft, chats.sessions.first().single { it.id == session }.draft)
    }

    @Test
    fun directExecutionDeletesTasksAndKeepsExistingCards() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        assertEquals(AgentExecutionMode.ConfirmEachTime, workbench.agentExecutionMode.value)
        createTask("report", "周报")
        sendProposal(agent, "修改周报标题", """[{"type":"adjustTask","taskId":"report","patch":{"title":"新周报"}}]""")
        val oldCard = chats.cards(session).first().single()
        assertEquals(CardStatus.Pending.name, oldCard.status)
        assertEquals("周报", workspace.read(calendar.today()).tree["report"]?.title)

        withContext(Dispatchers.Main.immediate) { workbench.setAgentExecutionMode(AgentExecutionMode.Direct) }
        val restored = WorkbenchPreferences(context.getSharedPreferences(workbenchName, Context.MODE_PRIVATE)) {}
        assertEquals(AgentExecutionMode.Direct, restored.agentExecutionMode.value)
        server.enqueue(propose("""[{"type":"deleteTask","taskId":"report"}]"""))
        server.enqueue(stream(frame("按你的要求处理。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) {
            assertTrue(agent.send("删除周报"))
            workbench.setAgentExecutionMode(AgentExecutionMode.ConfirmEachTime)
        }
        idle(agent)

        assertNull(workspace.read(calendar.today()).tree["report"])
        assertEquals(listOf(oldCard), chats.cards(session).first())
        val reply = chats.messages(session).first().last().text
        assertTrue(reply.contains("已执行以下改动\n周报\n删除任务"))
        repeat(3) { assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
        val payload = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)?.body).utf8()
        val messages = Json.parseToJsonElement(payload).jsonObject.getValue("messages").jsonArray
        val receipt = Json.parseToJsonElement(messages.last().jsonObject.getValue("content").jsonPrimitive.content).jsonObject
        assertEquals("staged_for_execution", receipt.getValue("status").jsonPrimitive.content)
        assertTrue("changes" in receipt)
        assertFalse("cards" in receipt)

        withContext(Dispatchers.Main.immediate) { agent.decideGroup(oldCard.version(), accept = true) }
        val stale = withTimeout(WAIT) { chats.cards(session).first { it.single().error != null }.single() }
        assertEquals(CardStatus.Pending.name, stale.status)
    }

    @Test
    fun directExecutionRollsBackEarlierGroupsWhenRevalidationFails() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        createTask("report", "周报")
        withContext(Dispatchers.Main.immediate) { workbench.setAgentExecutionMode(AgentExecutionMode.Direct) }
        server.enqueue(propose(CREATION_ACTIONS))
        server.enqueue(propose("""[{"type":"deleteTask","taskId":"report"}]"""))
        val releaseReply = CountDownLatch(1)
        val reply = frame("按你的要求处理。", finished = true) + DONE
        server.enqueue(MockResponse.Builder().setHeader("Content-Type", "text/event-stream")
            .body(object : MockResponseBody {
                override val contentLength = reply.encodeToByteArray().size.toLong()
                override fun writeTo(sink: BufferedSink) {
                    if (releaseReply.await(20, TimeUnit.SECONDS)) sink.writeUtf8(reply).flush()
                }
            })
            .build())
        try {
            withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建写报告并删除周报")) }
            repeat(3) { assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
            val report = requireNotNull(workspace.read(calendar.today()).tree["report"])
            assertEquals(TaskResult.Saved, workspace.setTaskCompleted(report.reference, true))
        } finally {
            releaseReply.countDown()
        }
        idle(agent)

        assertEquals(listOf("report"), workspace.read(calendar.today()).tasks.map { it.id })
        assertTrue(chats.cards(session).first().isEmpty())
        val request = chats.messages(session).first().single()
        assertEquals(RequestState.Failed.name, request.state)
        assertEquals("工作区或日期已变化，请重试", request.error)
    }

    @Test
    fun revisedTaskKeepsItsCardAndRequiresConfirmationOfTheDisplayedVersion() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        val day = calendar.today()
        createTask("report", "报告")
        val actions = """[
            {"type":"adjustTask","taskId":"report","patch":{"expectedDate":"${day.plusDays(2)}"},"arrangements":[{"target":{"date":"$day","scope":"先列结构"}}]},
            {"type":"split","taskId":"report","steps":[{"title":"写提纲"}]}
        ]"""
        sendProposal(agent, "把报告改期，再安排提纲", actions)
        val first = chats.cards(session).first().single()
        assertEquals("report", first.taskId)
        assertTrue(first.scope.contains("写提纲"))
        assertEquals(1, storage.readSnapshot().tasks.size)

        sendProposal(agent, "日期往后挪一天", actions.replace(day.plusDays(2).toString(), day.plusDays(3).toString()), first.version())
        val revised = chats.cards(session).first().single()
        assertEquals(first.id, revised.id)
        assertTrue(first.groupRevision != revised.groupRevision)
        chats.decideGroup(first.version(), true, workspace::confirmAgentProposal)
        assertEquals(1, storage.readSnapshot().tasks.size)

        chats.decideGroup(revised.version(), true, workspace::confirmAgentProposal)
        chats.decideGroup(revised.version(), true, workspace::confirmAgentProposal)
        val saved = storage.readSnapshot()
        assertEquals(day.plusDays(3), saved.tasks.single { it.id == "report" }.expectedEnd)
        val outline = saved.tasks.single { it.parentId == "report" }
        assertEquals("写提纲", outline.title)
        assertEquals("report", saved.arrangements.single().taskId)
        assertEquals("先列结构", saved.arrangements.single().scope)
        assertEquals(CardStatus.Accepted.name, chats.cards(session).first().single().status)
    }

    @Test
    fun agentCreatesRepeatWithStepsAndConfirmationLeavesOnlyParentInTodaysQueue() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        val day = calendar.today()
        val actions = """[
            {"type":"createTask","title":"打卡","rule":{"frequency":"daily"},"ref":"routine"},
            {"type":"split","taskId":"routine","steps":[{"title":"运动"},{"title":"学习"}]},
            {"type":"adjustTask","taskId":"routine","arrangements":[{"target":{"date":"$day","scope":"先运动"}}]}
        ]"""
        sendProposal(agent, "每天打卡，今天先运动", actions)
        val card = chats.cards(session).first().single()
        assertTrue(storage.readSnapshot().tasks.isEmpty())
        chats.decideGroup(card.version(), true, workspace::confirmAgentProposal)
        assertEquals(CardStatus.Accepted.name, chats.cards(session).first().single().status)

        val view = workspace.read(day)
        val task = view.tasks.single { it.parentId == null }
        val step = view.tasks.single { it.title == "运动" }
        assertEquals(task.id, storage.readSnapshot().arrangements.single().taskId)
        assertEquals("先运动", view.plan.arrangement(task)?.scope)
        assertEquals(task, view.plan.pendingGroups.single().root)
        assertEquals(true, view.status(step)?.canAct)
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(step.reference, true, day))
        assertEquals(49, workspace.read(day).tree.percent(task))
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(step.reference, false, day))
        assertEquals(0, workspace.read(day).tree.percent(task))
    }

    @Test
    fun dependentCardsRejectAndConfirmAsOneTransaction() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        createTask("report", "旧报告")
        val actions = """[
            {"type":"createTask","title":"核对数据","ref":"data"},
            {"type":"createTask","title":"撰写报告","ref":"writing"},
            {"type":"deleteTask","taskId":"report","includeChildren":true}
        ]"""
        sendProposal(agent, "考虑替换旧报告", actions)
        val firstGroup = chats.cards(session).first()
        assertEquals(3, firstGroup.size)
        assertEquals(1, firstGroup.map { it.version() }.distinct().size)
        chats.decideGroup(firstGroup.first().version(), false, workspace::confirmAgentProposal)
        assertEquals(setOf(CardStatus.Rejected.name), chats.cards(session).first().map { it.status }.toSet())
        assertEquals(listOf("旧报告"), storage.readSnapshot().tasks.map { it.title })

        sendProposal(agent, "重新提出拆分", actions)
        val pending = chats.pendingCards(session)
        val old = storage.readSnapshot().tasks.single()
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(old.reference, "用户改过的报告", "", null, null, null, emptyList()),
        ))
        val manuallyChanged = storage.readSnapshot()
        chats.decideGroup(pending.first().version(), true, workspace::confirmAgentProposal)
        assertEquals(manuallyChanged, storage.readSnapshot())
        assertEquals(3, chats.pendingCards(session).size)
        assertTrue(chats.pendingCards(session).all { it.error == "Changed" })

        sendProposal(agent, "以最新报告为基础，还是拆成两项", actions, pending.first().version())
        val refreshed = chats.pendingCards(session)
        assertEquals(pending.map { it.id }.toSet(), refreshed.map { it.id }.toSet())
        chats.decideGroup(refreshed.first().version(), true, workspace::confirmAgentProposal)
        assertTrue(chats.pendingCards(session).isEmpty())
        assertEquals(setOf("核对数据", "撰写报告"), storage.readSnapshot().tasks.map { it.title }.toSet())
        assertEquals(3, chats.cards(session).first().count { it.status == CardStatus.Accepted.name })
    }

    @Test
    fun cancellingDuringReplyDiscardsTheStagedGroupAndRetryCreatesItOnce() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        fun nodes(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
            yield(node)
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { yieldAll(nodes(it)) }
            }
        }
        fun visibleNodes(): Sequence<AccessibilityNodeInfo> {
            automation.clearCache()
            return automation.windows.asSequence().mapNotNull { it.root }.flatMap(::nodes)
        }
        fun findText(text: String) = visibleNodes().firstOrNull {
            it.isVisibleToUser && (it.text?.toString() == text || it.contentDescription?.toString() == text)
        }
        suspend fun awaitText(text: String): AccessibilityNodeInfo = withTimeoutOrNull(WAIT) {
            var node = findText(text)
            while (node == null) {
                delay(50)
                node = findText(text)
            }
            node
        } ?: error("界面未显示 $text。思考栏状态 ${visibleNodes().mapNotNull { it.stateDescription }.toList()}")
        server.enqueue(prepareCreation())
        val reasoning = event("""{"reasoning_content":"检查方案"}""", null)
        val answer = frame("方案已准备", finished = true) + DONE
        val releaseAnswer = CountDownLatch(1)
        server.enqueue(MockResponse.Builder().setHeader("Content-Type", "text/event-stream")
            .body(object : MockResponseBody {
                override val contentLength = (reasoning + answer).encodeToByteArray().size.toLong()

                override fun writeTo(sink: BufferedSink) {
                    sink.writeUtf8(reasoning).flush()
                    if (releaseAnswer.await(20, TimeUnit.SECONDS)) sink.writeUtf8(answer)
                }
            })
            .build())
        try {
            withContext(Dispatchers.Main.immediate) {
                activity.setContent {
                    PaceTheme(ThemeMode.Dark) { AgentSheet(agent, ZoneOffset.UTC, onClose = {}, onModelSettings = {}) }
                }
                assertTrue(agent.send("创建任务写报告"))
                assertEquals(ReplyActivity.Waiting, agent.running.value?.reply?.activity)
            }
            val thinking = withTimeoutOrNull(WAIT) { agent.running.first { it?.reply?.activity == ReplyActivity.Thinking } }
                ?: error("思考分片未到达。模型请求数 ${server.requestCount}，当前状态 ${agent.running.value?.reply?.activity}")
            assertEquals("检查方案", thinking?.reply?.reasoning)
            val label = awaitText("思考")
            assertNull(findText("检查方案"))
            val bounds = Rect().also(label::getBoundsInScreen)
            ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}"),
            ).use { it.readBytes() }
            awaitText("检查方案")
            withContext(Dispatchers.Main.immediate) { agent.cancel() }
            releaseAnswer.countDown()
            idle(agent)
            awaitText("已取消生成")
            assertNull(findText("思考"))
            assertNull(findText("检查方案"))
        } finally {
            releaseAnswer.countDown()
            withContext(Dispatchers.Main.immediate) { activity.finish() }
        }
        val request = chats.recentMessages(session).single()
        assertEquals(RequestState.Cancelled.name, request.state)
        assertEquals("创建任务写报告", request.text)
        assertTrue(chats.cards(session).first().isEmpty())
        assertTrue(storage.readSnapshot().tasks.isEmpty())

        server.enqueue(prepareCreation())
        server.enqueue(stream(frame("已准备，待确认", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(request)) }
        idle(agent)
        assertEquals(listOf("创建任务写报告", "已准备，待确认"), chats.recentMessages(session).map { it.text })
        val card = chats.cards(session).first().single()
        assertTrue(storage.readSnapshot().tasks.isEmpty())
        chats.decideGroup(card.version(), true, workspace::confirmAgentProposal)
        chats.decideGroup(card.version(), true, workspace::confirmAgentProposal)
        assertEquals("写报告", storage.readSnapshot().tasks.single().title)
    }

    @Test
    fun v1UpgradeKeepsUserMessagesAndHistoricalCards() = runBlocking {
        val session = chats.newSession()
        createTask("report", "本机任务")
        val request = requireNotNull(chats.beginTurn(session.id, "升级前消息", false, null))
        val report = storage.readSnapshot().tasks.single()
        assertEquals(TaskResult.Saved, workspace.changeToday(report.reference, calendar.today(), TodayAction.Enqueue))
        workspaceScope.coroutineContext[Job]?.cancelAndJoin()
        database.close()
        SQLiteDatabase.openDatabase(context.getDatabasePath(databaseName).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.restoreLegacyArrangementColumn()
            db.execSQL("DROP TABLE adjustment_groups")
            for (field in listOf("groupId", "groupRevision")) db.execSQL("ALTER TABLE adjustment_cards DROP COLUMN $field")
            for (field in listOf("commands", "guard")) db.execSQL("ALTER TABLE adjustment_cards ADD COLUMN $field TEXT NOT NULL DEFAULT ''")
            for (field in listOf("title", "description", "startDate", "expectedDate")) {
                db.execSQL("ALTER TABLE chat_sessions ADD COLUMN task_draft_$field TEXT")
            }
            db.execSQL("ALTER TABLE chat_sessions ADD COLUMN memory TEXT NOT NULL DEFAULT ''")
            db.execSQL("UPDATE chat_sessions SET memory = '以前的摘要' WHERE id = ?", arrayOf(session.id))
            db.execSQL(
                "INSERT INTO adjustment_cards (id,messageId,taskId,taskTitle,date,scope,reason,status) VALUES (?,?,?,?,?,?,?,?)",
                arrayOf("old", request.id, "report", "本机任务", calendar.today().toString(), "旧方案", "", "Pending"),
            )
            db.version = 1
        }
        openDatabase()
        assertEquals("本机任务", storage.readSnapshot().tasks.single().title)
        assertEquals("report", storage.readSnapshot().arrangements.single().taskId)
        assertEquals("升级前消息", chats.recentMessages(session.id).single().text)
        val previous = chats.cards(session.id).first().single()
        assertEquals("旧方案", previous.scope)
        assertEquals(CardStatus.Failed.name, previous.status)
        database.openHelper.readableDatabase.query("SELECT summary FROM archived_session_notes").use {
            assertTrue(it.moveToFirst())
            assertEquals("以前的摘要", it.getString(0))
        }
    }

    private suspend fun createTask(id: String, title: String) {
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, title, "", null, null, null, emptyList(), newTaskId = id),
        ))
    }

    private suspend fun sendProposal(agent: AgentCoordinator, text: String, actions: String, revision: ProposalVersion? = null) {
        server.enqueue(propose(actions, revision))
        server.enqueue(stream(frame("方案待确认。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send(text)) }
        idle(agent)
    }

    private fun openDatabase() {
        workspaceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        database = Room.databaseBuilder(context, PaceDatabase::class.java, databaseName).addMigrations(AdjustmentGroupsMigration, ParentArrangementsMigration).build()
        storage = RoomWorkspace(database, workspaceScope)
        workspace = Workspace(storage, calendar::today)
        chats = RoomChatStore(database)
    }

    private suspend fun newCoordinator(captureRequests: Boolean = false) =
        withContext(Dispatchers.Main.immediate) {
            AgentCoordinator(
                chats, workspace, calendar, workbench,
                FakeModelTransport(),
                settings, allowFake = false, scope = coordinatorScope, tools = tools,
                captureModelRequests = captureRequests,
            )
        }

    private suspend fun readySession(agent: AgentCoordinator): String =
        withTimeout(WAIT) { requireNotNull(agent.activeSessionId.first { it != null }) }

    private suspend fun idle(agent: AgentCoordinator) {
        withTimeout(WAIT) { agent.running.first { it == null } }
    }

    private fun prepareCreation() = propose(CREATION_ACTIONS)

    private fun propose(actions: String, revision: ProposalVersion? = null): MockResponse {
        val group = revision?.let { ""","groupId":${JsonPrimitive(it.id)},"revision":${JsonPrimitive(it.revision)}""" }.orEmpty()
        val arguments = JsonPrimitive("""{"actions":$actions,"reason":"用户要求调整计划"$group}""")
        val delta = """{"tool_calls":[{"index":0,"id":"proposal","type":"function","function":{"name":"proposeChange","arguments":$arguments}}]}"""
        return stream(event(delta, "tool_calls") + DONE)
    }

    private fun frame(content: String, finished: Boolean = false) =
        event("""{"content":${JsonPrimitive(content)}}""", if (finished) "stop" else null)

    private fun event(delta: String, finishReason: String?) =
        """data: {"id":"test-stream","created":1760000000,"model":"pace-test","object":"chat.completion.chunk","choices":[{"index":0,"delta":$delta,"finish_reason":${JsonPrimitive(finishReason)}}]}""" + "\n\n"

    private fun stream(body: String, delaySeconds: Long = 0) = MockResponse.Builder()
        .setHeader("Content-Type", "text/event-stream").body(body).bodyDelay(delaySeconds, TimeUnit.SECONDS).build()

    private fun CardRow.version() = ProposalVersion(requireNotNull(groupId), requireNotNull(groupRevision))

    private companion object {
        const val WAIT = 10_000L
        const val DONE = "data: [DONE]\n\n"
        const val CREATION_ACTIONS = """[{"type":"createTask","title":"写报告"}]"""
    }
}
