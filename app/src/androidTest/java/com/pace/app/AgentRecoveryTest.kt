package com.pace.app

import android.content.Context
import android.util.Base64
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.agent.Adjustment
import com.pace.app.agent.proposeArrangement
import com.pace.app.agent.AgentCoordinator
import com.pace.app.agent.AgentCommands
import com.pace.app.agent.AgentToolRunner
import com.pace.app.agent.CardStatus
import com.pace.app.agent.FakeModelTransport
import com.pace.app.agent.OpenAiModelTransport
import com.pace.app.agent.PreparedTurn
import com.pace.app.agent.RequestState
import com.pace.app.agent.TaskDraft
import com.pace.app.agent.TaskDraftUpdate
import com.pace.app.data.Energy
import com.pace.app.data.ModelSettingsStore
import com.pace.app.data.PaceDatabase
import com.pace.app.data.RoomChatStore
import com.pace.app.data.RoomWorkspace
import com.pace.app.data.SessionRow
import com.pace.app.data.ThemeMode
import com.pace.app.data.WorkbenchPreferences
import com.pace.app.data.WorkspaceRepository
import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.domain.Arrangement
import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatPlan
import com.pace.app.domain.RepeatRule
import com.pace.app.domain.TaskEdit
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskReference
import com.pace.app.domain.TaskResult
import com.pace.app.domain.TodayAction
import com.pace.app.domain.WorkspaceCalendar
import java.net.InetAddress
import java.net.Proxy
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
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
    private lateinit var workspace: RoomWorkspace
    private lateinit var chats: RoomChatStore
    private lateinit var workbench: WorkbenchPreferences
    private lateinit var settings: ModelSettingsStore
    private lateinit var server: MockWebServer
    private lateinit var tools: AgentToolRunner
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
            useHttps(serverTls.sslSocketFactory(), false)
            start(InetAddress.getByName("127.0.0.1"), 0)
        }
        client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .retryOnConnectionFailure(false)
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        tools = AgentToolRunner(OpenAiModelTransport(client))
        val address = "https://127.0.0.1:${server.port}/v1"
        assertNull(settings.save(address, "pace-test", "test-key"))
    }

    @After
    fun tearDown() = runBlocking {
        coordinatorScope.coroutineContext[Job]?.cancelAndJoin()
        if (::workspaceScope.isInitialized) workspaceScope.coroutineContext[Job]?.cancelAndJoin()
        if (::client.isInitialized) client.connectionPool.evictAll()
        if (::server.isInitialized) server.shutdown()
        if (::database.isInitialized) database.close()
        if (::context.isInitialized) {
            context.deleteDatabase(databaseName)
            context.deleteSharedPreferences(workbenchName)
            context.deleteSharedPreferences(modelName)
        }
        Unit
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
        assertEquals(setOf("本机任务", "写报告"), database.taskDao().readWorkspace().map { it.task.toTask().title }.toSet())
        assertEquals(2, server.requestCount)
        repeat(2) {
            val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("Bearer test-replacement-key", request.getHeader("Authorization"))
            val payload = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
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
    fun switchingConversationsKeepsPreviewCancelAndRetryWithTheirOriginalSession() = runBlocking {
        server.protocolNegotiationEnabled = false
        val agent = newCoordinator()
        val original = readySession(agent)
        val other = chats.newSession().id
        chats.saveDraft(other, "另一段对话的草稿")
        server.enqueue(prepareCreation())
        server.enqueue(openStream(frame("原会话的流式回复")))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        withTimeout(WAIT) { agent.running.first { it?.preview == "原会话的流式回复" } }

        withContext(Dispatchers.Main.immediate) {
            agent.select(other)
            assertEquals(original, agent.running.value?.sessionId)
            assertFalse(agent.send("不应写入的同时请求"))
            agent.deleteSession(original)
            assertNotNull(agent.error.value)
        }
        val otherView = withTimeout(WAIT) { agent.conversation.first { it?.sessionId == other } }
        assertTrue(requireNotNull(otherView).messages.isEmpty())
        withContext(Dispatchers.Main.immediate) {
            agent.saveDraft(other, "切换后继续编辑的草稿")
            agent.select(original)
            agent.cancel()
            agent.select(other)
        }
        idle(agent)
        val cancelled = chats.recentMessages(original).single()
        assertEquals(RequestState.Cancelled.name, cancelled.state)
        assertTrue(database.taskDao().readWorkspace().isEmpty())

        server.enqueue(prepareCreation())
        server.enqueue(stream(frame("已添加写报告", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) {
            agent.select(original)
            assertTrue(agent.retry(cancelled))
            agent.select(other)
        }
        idle(agent)
        assertEquals(other, agent.activeSessionId.value)
        assertEquals(listOf(cancelled.id, "${cancelled.id}-assistant"), chats.recentMessages(original).map { it.id })
        assertTrue(chats.recentMessages(other).isEmpty())
        assertEquals("切换后继续编辑的草稿", database.chatDao().session(other)?.draft)
        assertEquals("写报告", database.taskDao().readWorkspace().single().task.toTask().title)
        assertEquals(4, server.requestCount)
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
    fun cancellationDuringFinalPreviewDiscardsPreparedActionsAndRetryCommitsOnce() = runBlocking {
        server.protocolNegotiationEnabled = false
        val agent = newCoordinator()
        val session = readySession(agent)
        server.enqueue(prepareCreation())
        server.enqueue(openStream(frame("先给出一部分回复")))

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        withTimeout(WAIT) { agent.running.first { it?.preview == "先给出一部分回复" } }
        assertTrue(database.taskDao().readWorkspace().isEmpty())
        assertTrue(chats.cards(session).first().isEmpty())
        withContext(Dispatchers.Main.immediate) { agent.cancel() }
        idle(agent)

        val interrupted = chats.recentMessages(session).single()
        assertEquals(RequestState.Cancelled.name, interrupted.state)
        assertTrue(database.taskDao().readWorkspace().isEmpty())
        server.enqueue(prepareCreation())
        server.enqueue(stream(frame("已添加写报告", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(interrupted)) }
        idle(agent)

        val messages = chats.recentMessages(session)
        assertEquals(listOf(interrupted.id, "${interrupted.id}-assistant"), messages.map { it.id })
        assertEquals(RequestState.Completed.name, messages.first().state)
        assertEquals("已添加写报告", messages.last().text)
        assertEquals("写报告", database.taskDao().readWorkspace().single().task.toTask().title)
        assertTrue(chats.cards(session).first().isEmpty())
        assertEquals(4, server.requestCount)
    }

    @Test
    fun interruptedStreamAndRecoverableErrorsUseOnlyThreeAutomaticRetries() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        server.enqueue(prepareCreation())
        server.enqueue(stream(frame("这一段没有生成完整")))
        repeat(3) { server.enqueue(MockResponse().setResponseCode(503)) }
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        idle(agent)

        val failed = chats.recentMessages(session).single()
        assertEquals(RequestState.Failed.name, failed.state)
        assertTrue(failed.error.orEmpty().contains("HTTP 503"))
        assertEquals(5, server.requestCount)
        assertTrue(database.taskDao().readWorkspace().isEmpty())
        assertTrue(chats.cards(session).first().isEmpty())

        server.enqueue(MockResponse().setResponseCode(401).setBody("sensitive remote diagnostic"))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(failed)) }
        idle(agent)
        val rejected = chats.recentMessages(session).single()
        assertEquals(failed.id, rejected.id)
        assertEquals(RequestState.Failed.name, rejected.state)
        assertEquals("模型服务鉴权失败，请检查 API Key", rejected.error)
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
            server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(payload))
        }
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        idle(agent)
        val first = chats.recentMessages(session).single()
        assertEquals(RequestState.Failed.name, first.state)
        assertEquals("模型服务额度不足，请检查服务账户的额度", first.error)
        assertEquals(1, server.requestCount)

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(first)) }
        idle(agent)
        val second = chats.recentMessages(session).single()
        assertEquals(first.id, second.id)
        assertEquals(first.error, second.error)
        assertEquals(2, server.requestCount)
        assertTrue(workspace.readSnapshot().tasks.isEmpty())
        assertTrue(chats.cards(session).first().isEmpty())
    }

    @Test
    fun rateLimitWaitAndHttpRetryBudgetBelongToTheTurn() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "2"))
        server.enqueue(prepareCreation())
        server.enqueue(stream(frame("报告已创建", finished = true) + DONE))

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertNull("Server requested a two-second pause", server.takeRequest(1, TimeUnit.SECONDS))
        idle(agent)
        assertEquals(RequestState.Completed.name, chats.recentMessages(session).first().state)
        assertEquals(3, server.requestCount)
        val saved = database.taskDao().readWorkspace()
        assertEquals("写报告", saved.single().task.title)

        server.enqueue(MockResponse().setResponseCode(429)
            .setHeader("Date", "Wed, 09 Dec 2026 10:00:00 GMT")
            .setHeader("Retry-After", "Wed, 09 Dec 2026 10:03:00 GMT"))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("再记一件事")) }
        idle(agent)
        val limited = chats.recentMessages(session).last()
        assertEquals(RequestState.Failed.name, limited.state)
        assertTrue(limited.error.orEmpty().contains("HTTP 429"))
        assertEquals(4, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "30"))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(limited)) }
        withTimeout(WAIT) { agent.running.first { it?.retry == 1 } }
        withContext(Dispatchers.Main.immediate) { agent.cancel() }
        idle(agent)
        val cancelled = chats.recentMessages(session).last()
        assertEquals(limited.id, cancelled.id)
        assertEquals(RequestState.Cancelled.name, cancelled.state)
        assertEquals(5, server.requestCount)

        repeat(8) { server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0")) }
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(cancelled)) }
        idle(agent)
        val exhausted = chats.recentMessages(session).last()
        assertEquals(limited.id, exhausted.id)
        assertTrue(exhausted.error.orEmpty().contains("HTTP 503"))
        assertEquals(9, server.requestCount)
        assertEquals(saved, database.taskDao().readWorkspace())
    }

    @Test
    fun invalidFinalResponseCannotCommitPreparedChangesOrTriggerRetries() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        val malformed = """{"choices":[{"delta":{"content":"已创建","tool_calls":[{"function":{"name":"prepareTurn"}}]},"finish_reason":"stop"}]}"""
        server.enqueue(prepareCreation())
        server.enqueue(stream("data: $malformed\n\n$DONE"))

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        idle(agent)
        val failed = chats.recentMessages(session).single()
        assertEquals(RequestState.Failed.name, failed.state)
        assertEquals("模型返回了无法读取的流式数据", failed.error)
        assertEquals(2, server.requestCount)
        assertTrue(database.taskDao().readWorkspace().isEmpty())

        server.enqueue(prepareCreation())
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json; charset=utf-8")
            .setBody("""{"error":{"message":"synthetic server diagnostic"}}"""))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.retry(failed)) }
        idle(agent)
        val json = chats.recentMessages(session).single()
        assertEquals(failed.id, json.id)
        assertEquals("模型服务未返回流式回复，请检查服务地址", json.error)
        assertEquals(4, server.requestCount)
        assertTrue(database.taskDao().readWorkspace().isEmpty())
    }

    @Test
    fun completeToolAndAnswerFramesFinishWhileTheirConnectionsRemainOpen() = runBlocking {
        server.protocolNegotiationEnabled = false
        val agent = newCoordinator()
        val session = readySession(agent)
        server.enqueue(openStream(prepareFrame(CREATION_ACTIONS) + endFrame("tool_calls")))
        server.enqueue(openStream(frame("报告已创建", finished = true)))

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        idle(agent)

        val messages = chats.recentMessages(session)
        assertEquals(2, messages.size)
        assertEquals(RequestState.Completed.name, messages.first().state)
        assertEquals("报告已创建", messages.last().text)
        assertEquals("写报告", database.taskDao().readWorkspace().single().task.toTask().title)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun aTerminalLineWithoutItsBlankEventDelimiterCannotCommitPreparedChanges() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        server.enqueue(prepareCreation())
        server.enqueue(stream(frame("中断的末帧", finished = true).dropLast(1)))
        repeat(3) { server.enqueue(MockResponse().setResponseCode(503)) }

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        idle(agent)

        val messages = chats.recentMessages(session)
        assertEquals(1, messages.size)
        val failed = messages.single()
        assertEquals(RequestState.Failed.name, failed.state)
        assertTrue(database.taskDao().readWorkspace().isEmpty())
        assertEquals(5, server.requestCount)
    }

    @Test
    fun aToolEndingWithoutAnyToolCallCannotCommitTheFinalAnswer() = runBlocking {
        val agent = newCoordinator()
        val session = readySession(agent)
        server.enqueue(prepareCreation())
        server.enqueue(stream(frame("终答没有正常结束") + endFrame("tool_calls") + DONE))

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("创建任务写报告")) }
        idle(agent)

        val messages = chats.recentMessages(session)
        assertEquals(1, messages.size)
        val failed = messages.single()
        assertEquals(RequestState.Failed.name, failed.state)
        assertEquals("模型未返回工具调用", failed.error)
        assertTrue(database.taskDao().readWorkspace().isEmpty())
        assertEquals(2, server.requestCount)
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
    fun contextPreviewMatchesTheNextRequestWithoutSendingOrSharingAnotherSession() = runBlocking {
        val date = calendar.today()
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, "客户演示", "需要确认演示环境", null, null, null, emptyList(), newTaskId = "demo"),
        ))
        workbench.savePreference("保留缓冲时间")
        workbench.reportEnergy(Energy.Steady)
        val session = chats.newSession().id
        repeat(13) { index ->
            val old = requireNotNull(chats.beginTurn(session, "较早的原话 $index", false, null))
            chats.endTurn(old, RequestState.Failed)
        }
        val recent = requireNotNull(chats.beginTurn(session, "讨论客户演示", false, null))
        chats.commit(recent, PreparedTurn(
            "先确认素材。", adjustments = listOf(proposeArrangement(workspace.readSnapshot(), "demo", "客户演示", date, "核对演示素材", "准备实测")),
            memory = "本会话摘要内容", taskDraftUpdate = TaskDraftUpdate(TaskDraft("另一项待记录的工作", "等客户回电")),
        ))
        val other = chats.newSession().id
        val unrelated = requireNotNull(chats.beginTurn(other, "另一段对话里的内容", false, null))
        chats.endTurn(unrelated, RequestState.Failed)
        workbench.rememberSession(session)
        val draft = "  客户演示下一步怎么做？  "
        chats.saveDraft(session, draft)
        val agent = newCoordinator()
        assertEquals(session, readySession(agent))

        val before = chats.recentMessages(session, 40)
        val expectedHistory = before.takeLast(11)
        val preview = requireNotNull(agent.previewContext(session, draft)).joinToString("")
        assertNull(agent.previewContext(other, draft))
        assertTrue(listOf("状态平稳", "保留缓冲时间", "需要确认演示环境", "本会话摘要内容", "等客户回电", "核对演示素材", draft.trim())
            .all(preview::contains))
        assertTrue(expectedHistory.all { preview.contains(it.text) })
        assertTrue(before.dropLast(11).none { preview.contains("${it.text}\n") })
        assertFalse(preview.contains("另一段对话里的内容"))
        val longDraft = "a".repeat(1_199) + "🌱" + "b".repeat(2_400) + "预览末尾"
        val chunks = requireNotNull(agent.previewContext(session, longDraft))
        assertTrue(chunks.all { it.length <= 1_200 && !it.last().isHighSurrogate() })
        assertTrue(chunks.joinToString("").endsWith("当前输入\n$longDraft"))
        assertEquals(0, server.requestCount)
        assertEquals(before, chats.recentMessages(session, 40))
        assertEquals(draft, chats.sessions.first().single { it.id == session }.draft)

        server.enqueue(prepareActions("[]", "conversation"))
        server.enqueue(stream(frame("先检查演示环境。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send(draft)) }
        idle(agent)
        val payload = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8()
        val messages = Json.parseToJsonElement(payload).jsonObject.getValue("messages").jsonArray.map { it.jsonObject }
        assertEquals(expectedHistory.map { it.text } + draft.trim(), messages.drop(1).map { it.getValue("content").jsonPrimitive.content })
        val system = messages.first().getValue("content").jsonPrimitive.content
        assertTrue(listOf("状态平稳", "保留缓冲时间", "需要确认演示环境", "本会话摘要内容", "等客户回电", "核对演示素材").all(system::contains))
        assertFalse(payload.contains("另一段对话里的内容"))
        assertEquals(RequestState.Completed.name, chats.recentMessages(session).last().state)
        assertNull(agent.modelRequestPreview.value)
    }

    @Test
    fun reportingOrClearingEnergyUsesOnlyTheLatestStateWhenSending() = runBlocking {
        val today = calendar.today()
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, "客户演示", "确认演示环境", null, null, null, emptyList(), newTaskId = "demo"),
        ))
        val task = withTimeout(WAIT) { workspace.snapshot.first { it.tasks.isNotEmpty() }.tasks.single() }
        assertEquals(TaskResult.Saved, workspace.changeToday(task.reference, today, TodayAction.Enqueue))
        val original = withTimeout(WAIT) { workspace.snapshot.first { it.arrangements.isNotEmpty() } }
        val session = chats.newSession().id
        val earlier = requireNotNull(chats.beginTurn(session, "请先给个建议", false, null))
        chats.commit(earlier, PreparedTurn(
            "可以先核对演示素材。", adjustments = listOf(
                proposeArrangement(original, task.id, task.title, today, "核对演示素材", "准备实测"),
            ),
        ))
        val pending = chats.cards(session).first().single()
        assertEquals(CardStatus.Pending.name, pending.status)
        workbench.rememberSession(session)
        val prefs = context.getSharedPreferences(workbenchName, Context.MODE_PRIVATE)
        val agent = newCoordinator()
        assertEquals(session, readySession(agent))

        withContext(Dispatchers.Main.immediate) { agent.saveDraft(session, "还没发送的草稿") }
        workbench.reportEnergy(Energy.High)
        workbench.reportEnergy(Energy.Tired)
        workbench.reportEnergy(Energy.Steady)
        workbench.setTheme(ThemeMode.Dark)
        workbench.savePreference("给演示预留缓冲")
        assertEquals("还没发送的草稿", agent.sessions.value.single().draft)
        val restarted = WorkbenchPreferences(prefs) {}
        assertEquals(ThemeMode.Dark, restarted.theme.value)
        val reported = requireNotNull(restarted.energy.value)
        assertEquals(Energy.Steady, reported.value)
        assertEquals(requireNotNull(workbench.energy.value).updatedAt.toEpochMilli(), reported.updatedAt.toEpochMilli())

        withContext(Dispatchers.Main.immediate) { agent.saveDraft(session, "重新分析") }
        assertEquals(0, server.requestCount)
        assertEquals(original, workspace.snapshot.value)
        assertEquals(pending, chats.cards(session).first().single())

        val input = "结合我现在的状态重新看看"
        server.enqueue(prepareActions("[]", "conversation"))
        server.enqueue(stream(frame("可以留出缓冲时间。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send(input)) }
        idle(agent)
        val request = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8()
        val messages = Json.parseToJsonElement(request).jsonObject.getValue("messages").jsonArray
        val system = messages.first().jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(system.contains("用户手动报告能量 状态平稳，记录于 ${workbench.energy.value?.updatedAt}"))
        assertFalse(system.contains("用户手动报告能量 精力充足"))
        assertFalse(system.contains("用户手动报告能量 有些疲惫"))
        assertTrue(system.contains("用户明确偏好 给演示预留缓冲"))
        assertTrue(system.contains("当天安排\n"))
        assertTrue(system.contains(task.title))
        assertEquals(input, messages.last().jsonObject.getValue("content").jsonPrimitive.content)
        requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals(2, server.requestCount)
        assertEquals(original, workspace.snapshot.value)
        assertEquals(pending, chats.cards(session).first().single())

        workbench.reportEnergy(null)
        workbench.savePreference("")
        val cleared = WorkbenchPreferences(prefs) {}
        assertNull(cleared.energy.value)
        assertEquals("", cleared.preference.value)
        val preview = requireNotNull(agent.previewContext(session, "再查看一下")).joinToString("")
        assertTrue(preview.contains("当前能量 尚未说明"))
        assertFalse(preview.contains("用户手动报告能量 状态平稳"))
        assertFalse(preview.contains("用户明确偏好 给演示预留缓冲"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun timeOnlyTurnKeepsItsLocalTimeUntilTheNextTurn() = runBlocking {
        val instant = Instant.parse("2026-12-31T16:13:47Z")
        calendar = WorkspaceCalendar(Clock.fixed(instant, ZoneOffset.UTC)) { localZone }
        localZone = ZoneId.of("Asia/Shanghai")
        val agent = newCoordinator()
        val session = readySession(agent)
        val original = workspace.readSnapshot()
        val input = "每天晚上 11:30 睡，早上 7:30 起。只告诉我现在的系统本地时间，用 YYYY-MM-DD HH:mm 格式，不用记录或安排。"
        val shanghaiTime = "2027-01-01 00:13"
        val losAngelesTime = "2026-12-31 08:13"
        val allowFirstResponse = CountDownLatch(1)
        val requestNumber = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (requestNumber.incrementAndGet()) {
                1 -> if (allowFirstResponse.await(5, TimeUnit.SECONDS)) prepareActions("[]", "conversation")
                    else MockResponse().setResponseCode(500)
                2 -> stream(frame(shanghaiTime, finished = true) + DONE)
                3 -> prepareActions("[]", "conversation")
                4 -> stream(frame(losAngelesTime, finished = true) + DONE)
                else -> MockResponse().setResponseCode(400)
            }
        }
        fun nextRequest() = Json.parseToJsonElement(
            requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8(),
        ).jsonObject
        fun JsonObject.messages() = getValue("messages").jsonArray.map { it.jsonObject }
        fun JsonObject.content() = getValue("content").jsonPrimitive.content
        fun String.localTime() = lineSequence().map(String::trimStart).firstOrNull {
            it.startsWith("本轮设备本地时间 ")
        }

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send(input)) }
        val first = nextRequest().messages()
        localZone = ZoneId.of("America/Los_Angeles")
        allowFirstResponse.countDown()
        idle(agent)
        val final = nextRequest()

        assertEquals(input, first.last().content())
        val system = first.first().content()
        assertEquals("本轮设备本地时间 $shanghaiTime Asia/Shanghai", system.localTime())
        assertTrue(system.contains("计划钟点"))
        assertTrue(system.contains("用 conversation 和空 actions"))
        assertTrue(system.contains("只输出该格式的本地时间"))
        assertEquals(system, final.messages().first().content())
        assertFalse("tools" in final)
        val receipt = Json.parseToJsonElement(final.messages().last().content()).jsonObject
        assertEquals(0, receipt.getValue("direct").jsonPrimitive.int)
        assertEquals(0, receipt.getValue("pendingCards").jsonPrimitive.int)
        assertEquals(shanghaiTime, chats.recentMessages(session).last().text)

        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("换时区后，再报一次当前时间。")) }
        idle(agent)
        val next = nextRequest().messages()
        assertEquals("本轮设备本地时间 $losAngelesTime America/Los_Angeles", next.first().content().localTime())
        assertTrue(next.any { it.content() == shanghaiTime })
        assertEquals(next.first(), nextRequest().messages().first())
        assertEquals(losAngelesTime, chats.recentMessages(session).last().text)
        assertEquals(original, workspace.readSnapshot())
        assertTrue(chats.cards(session).first().isEmpty())
        assertEquals(4, server.requestCount)
    }

    @Test
    fun debugPreviewUsesTheActualLastRequestAndRedactsTheCredentialInMessagesAndToolArguments() = runBlocking {
        val key = "fixture-\"quoted\\token"
        val address = "https://127.0.0.1:${server.port}/v1"
        assertNull(settings.save(address, "pace-debug-test", key))
        val agent = newCoordinator(captureRequests = true)
        val session = readySession(agent)
        assertNull(agent.modelRequestPreview.value)

        val summary = JsonPrimitive("核对 $key")
        server.enqueue(stream(prepareFrame("[]", "conversation", """{"summary":$summary}""") + DONE))
        server.enqueue(stream(frame("已确认。", finished = true) + DONE))
        val input = "核对测试输入 $key"
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send(input)) }
        idle(agent)

        requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        val wire = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        assertEquals("Bearer $key", wire.getHeader("Authorization"))
        val actual = Json.parseToJsonElement(wire.body.readUtf8()).jsonObject
        assertEquals(input, actual.getValue("messages").jsonArray[1].jsonObject.getValue("content").jsonPrimitive.content)
        assertTrue("tools" !in actual)

        val preview = requireNotNull(agent.modelRequestPreview.value)
        assertEquals(session, preview.sessionId)
        assertTrue(preview.chunks.all { it.length <= 1_200 })
        val text = preview.chunks.joinToString("")
        assertFalse(text.contains(key))
        assertFalse(text.contains("quoted"))
        assertFalse(text.contains("Authorization"))
        val captured = Json.parseToJsonElement(text).jsonObject
        assertEquals(actual.getValue("model"), captured.getValue("model"))
        assertEquals(actual.getValue("stream"), captured.getValue("stream"))
        val messages = captured.getValue("messages").jsonArray.map { it.jsonObject }
        assertEquals("核对测试输入 [已隐藏]", messages[1].getValue("content").jsonPrimitive.content)
        val call = messages[2].getValue("tool_calls").jsonArray.single().jsonObject.getValue("function").jsonObject
        val arguments = Json.parseToJsonElement(call.getValue("arguments").jsonPrimitive.content).jsonObject
        assertEquals("核对 [已隐藏]", arguments.getValue("memory").jsonObject.getValue("summary").jsonPrimitive.content)
        assertEquals(actual.getValue("messages").jsonArray.last(), messages.last())

        val other = chats.newSession().id
        withContext(Dispatchers.Main.immediate) {
            agent.select(other)
            agent.deleteSession(session)
        }
        withTimeout(WAIT) { agent.modelRequestPreview.first { it == null } }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun pagesEarlierConversationWithoutRepeatingTheRecentWindowOrReadingAnotherSession() = runBlocking {
        val session = chats.newSession().id
        repeat(76) { index ->
            val user = requireNotNull(chats.beginTurn(session, "原话第 $index 条", false, null))
            if (index == 19) chats.commit(user, PreparedTurn("已记下旧会话里的回答。"))
            else chats.endTurn(user, RequestState.Cancelled)
        }
        val history = chats.recentMessages(session, 100)
        val recent = history.takeLast(11)
        val firstPage = history.dropLast(11).takeLast(20)
        val secondPage = history.dropLast(31).takeLast(40)

        val today = calendar.today()
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "归档", "", null, null, null, emptyList(), newTaskId = "archive",
        )))
        val before = workspace.readSnapshot()
        val task = before.tasks.single()
        val other = chats.newSession().id
        val foreign = requireNotNull(chats.beginTurn(other, "另一段会话的私有原话", false, null))
        chats.commit(foreign, PreparedTurn("另一段会话的回复", adjustments = listOf(
            proposeArrangement(before, task.id, task.title, today, "另一段会话的范围", "另一段会话的理由"),
        )))
        val card = chats.cards(other).first().single()
        workbench.rememberSession(session)
        val agent = newCoordinator()
        assertEquals(session, readySession(agent))

        server.enqueue(stream(toolFrame("readConversation", """{"before":"${foreign.id}"}""") + DONE))
        server.enqueue(stream(toolFrame("readConversation", "{}") + DONE))
        server.enqueue(stream(toolFrame("readConversation", """{"before":"${firstPage.first().id}","limit":75}""") + DONE))
        server.enqueue(prepareActions("""[{"type":"resolve","mode":"direct","proposalId":"${card.messageId}",
            "cardIds":["${card.id}"],"decision":"accept"}]""".trimIndent()))
        server.enqueue(prepareActions("[]", "conversation"))
        server.enqueue(stream(frame("我找到了此前的原话。你说的是哪一项方案？", finished = true) + DONE))
        val input = "之前怎么说的？就按这个来。"
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send(input)) }
        idle(agent)

        val requests = List(6) { requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8() }
        fun messages(index: Int) = Json.parseToJsonElement(requests[index]).jsonObject.getValue("messages").jsonArray
        fun receipt(index: Int) = Json.parseToJsonElement(messages(index).last().jsonObject.getValue("content").jsonPrimitive.content)
        fun page(index: Int) = receipt(index).jsonArray.map {
            val row = it.jsonObject
            Triple(row.getValue("id").jsonPrimitive.content, row.getValue("role").jsonPrimitive.content,
                row.getValue("text").jsonPrimitive.content)
        }

        assertTrue(receipt(1).jsonArray.isEmpty())
        assertEquals(firstPage.map { Triple(it.id, it.role.lowercase(), it.text) }, page(2))
        assertEquals(secondPage.map { Triple(it.id, it.role.lowercase(), it.text) }, page(3))
        assertEquals(recent.map { it.text } + input, messages(0).drop(1).map { it.jsonObject.getValue("content").jsonPrimitive.content })
        val prompt = messages(0).first().jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(prompt.contains("本会话有更早的原话可查询"))
        assertEquals("找不到本会话中的待确认卡片", receipt(4).jsonObject.getValue("reason").jsonPrimitive.content)
        assertTrue(requests.none { it.contains("另一段会话") })
        assertEquals(card, chats.cards(other).first().single())
        assertTrue(chats.cards(session).first().isEmpty())
        assertEquals(before, workspace.readSnapshot())
        assertEquals("我找到了此前的原话。你说的是哪一项方案？", chats.recentMessages(session).last().text)
    }

    @Test
    fun correctingExistingTaskReportsTheActualChangeAndARepeatedCorrectionIsUnchanged() = runBlocking {
        val today = calendar.today()
        val taskId = "demo"
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "准备演示", "面向内部同事。", null, null, today.plusDays(2), emptyList(), newTaskId = taskId,
        )))
        val original = workspace.readSnapshot().tasks.single()
        assertEquals(TaskResult.Saved, workspace.changeToday(original.reference, today, TodayAction.Enqueue))
        val originalArrangement = workspace.readSnapshot().arrangements.single()
        val agent = newCoordinator()
        val session = readySession(agent)
        val correction = """{"type":"adjustTask","mode":"direct","taskId":"$taskId",
          "patch":{"description":"面向客户。","expectedDate":"$today"}}""".trimIndent()

        suspend fun send(input: String, answer: String, actions: String): JsonObject {
            server.enqueue(prepareActions(actions))
            server.enqueue(stream(frame(answer, finished = true) + DONE))
            withContext(Dispatchers.Main.immediate) { assertTrue(agent.send(input)) }
            idle(agent)
            requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            val body = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8()
            val receipt = Json.parseToJsonElement(body).jsonObject.getValue("messages").jsonArray.last()
                .jsonObject.getValue("content").jsonPrimitive.content
            return Json.parseToJsonElement(receipt).jsonObject
        }

        val first = send("演示改到周三了，面向客户，不是内部同事。更新一下。", "已更新客户演示。", "[$correction,$correction]")
        assertEquals(1, first.getValue("direct").jsonPrimitive.int)
        val outcomes = first.getValue("directResults").jsonArray.map { it.jsonObject }
        val effect = outcomes.first()
        assertEquals("adjustTask", effect.getValue("type").jsonPrimitive.content)
        assertEquals(taskId, effect.getValue("taskId").jsonPrimitive.content)
        assertEquals(listOf("true", "false"), outcomes.map { it.getValue("changed").jsonPrimitive.content })
        val updated = workspace.readSnapshot()
        val task = updated.tasks.single()
        assertEquals(taskId, task.id)
        assertEquals("面向客户。", task.description)
        assertEquals(today, task.expectedEnd)
        assertEquals(originalArrangement, updated.arrangements.single())

        val repeated = send("再确认一下，面向客户，周三交。", "当前记录已经符合要求。", "[$correction]")
        assertEquals(0, repeated.getValue("direct").jsonPrimitive.int)
        assertEquals("false", repeated.getValue("directResults").jsonArray.single().jsonObject
            .getValue("changed").jsonPrimitive.content)
        assertEquals(updated, workspace.readSnapshot())
        assertTrue(chats.cards(session).first().isEmpty())
        assertEquals("当前记录已经符合要求。", chats.recentMessages(session).last().text)
    }

    @Test
    fun malformedActionBatchesAreCorrectableWithoutWritingEarlierActions() = runBlocking {
        val today = calendar.today()
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "准备报告", "原说明", null, null, today, emptyList(), newTaskId = "report",
        )))
        val task = workspace.readSnapshot().tasks.single()
        assertEquals(TaskResult.Saved, workspace.changeToday(task.reference, today, TodayAction.Enqueue))
        val before = workspace.readSnapshot()
        val agent = newCoordinator()
        val session = readySession(agent)

        server.enqueue(prepareActions("""
            [{"type":"split","mode":"direct","taskId":"report","steps":[{"title":"误加步骤"}]},
             {"type":"adjustTask","mode":"direct","taskId":"report","patch":{"description":42}}]
        """))
        server.enqueue(prepareActions("""
            [{"type":"adjustTask","mode":"proposal","taskId":"report","reason":"先核对材料",
              "arrangements":[{"fromDate":"$today","target":{"date":"$today","scope":false}}]}]
        """))
        server.enqueue(prepareActions("""
            [{"type":"adjustTask","mode":"direct","taskId":"report","patch":{"description":"原说明。等待数据。"}}]
        """))
        server.enqueue(stream(frame("已记录等待数据。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("请记下报告还在等待数据。")) }
        idle(agent)

        requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        val receipts = (1..3).map {
            val body = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8()
            val message = Json.parseToJsonElement(body).jsonObject.getValue("messages").jsonArray.last().jsonObject
            Json.parseToJsonElement(message.getValue("content").jsonPrimitive.content).jsonObject
        }
        assertTrue(receipts[0].getValue("reason").jsonPrimitive.content.contains("description"))
        assertTrue(receipts[1].getValue("reason").jsonPrimitive.content.contains("scope"))
        assertEquals(1, receipts[2].getValue("direct").jsonPrimitive.int)
        val after = workspace.readSnapshot()
        val updated = after.tasks.single()
        assertEquals(task.copy(description = "原说明。等待数据。", version = updated.version), updated)
        assertEquals(before.arrangements, after.arrangements)
        assertTrue(chats.cards(session).first().isEmpty())
        assertEquals("已记录等待数据。", chats.recentMessages(session).last().text)
    }

    @Test
    fun anUnchangedCorrectionCannotConfirmStaleDataAfterAManualEdit() = runBlocking {
        val today = calendar.today()
        val taskId = "demo"
        val edit = TaskEdit(null, "准备演示", "面向客户。", null, null, today, emptyList(), newTaskId = taskId)
        assertEquals(TaskResult.Saved, workspace.editTask(edit))
        val agent = newCoordinator()
        val session = readySession(agent)
        val finalRequested = CompletableDeferred<Unit>()
        val finish = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val payload = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                if ("tools" in payload) return prepareActions("""[{"type":"adjustTask","mode":"direct","taskId":"$taskId",
                    "patch":{"description":"面向客户。","expectedDate":"$today"}}]""")
                finalRequested.complete(Unit)
                check(finish.await(15, TimeUnit.SECONDS))
                return stream(frame("当前记录已经符合要求。", finished = true) + DONE)
            }
        }
        try {
            withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("请把演示改成面向客户，今天交。")) }
            withTimeout(WAIT) { finalRequested.await() }
            val current = workspace.readSnapshot().tasks.single()
            assertEquals(TaskResult.Saved, workspace.editTask(edit.copy(task = current.reference, description = "面向合作伙伴。")))
        } finally {
            finish.countDown()
        }
        idle(agent)

        assertEquals("面向合作伙伴。", workspace.readSnapshot().tasks.single().description)
        val request = chats.recentMessages(session).single()
        assertEquals(RequestState.Failed.name, request.state)
        assertEquals("工作区或日期已变化，请重试", request.error)
    }

    @Test
    fun historyTrimmingRetainsTheSessionCheckingTodayBeforeItsRequestIsStored() = runBlocking {
        val today = calendar.today()
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "准备报告", "", null, null, today, emptyList(), newTaskId = "report",
        )))
        val task = workspace.readSnapshot().tasks.single()
        val original = chats.newSession().id
        val earlier = requireNotNull(chats.beginTurn(original, "先看看准备报告的范围", false, null))
        chats.commit(earlier, PreparedTurn("可以先检查材料。", adjustments = listOf(
            proposeArrangement(workspace.readSnapshot(), task.id, task.title, today, "检查材料", "先确定范围"),
        )))
        val card = chats.cards(original).first().single()
        chats.saveDraft(original, "尚未发送的草稿")
        val evicted = chats.newSession().id
        val disposable = requireNotNull(chats.beginTurn(evicted, "最旧的可淘汰对话", false, null))
        chats.endTurn(disposable, RequestState.Cancelled)
        database.withTransaction {
            repeat(998) { index ->
                database.chatDao().insertSession(SessionRow("fixture-$index", "会话 $index", "", 0L, activityOrder = 100L + index))
            }
        }
        assertEquals(1_000, chats.sessions.first().size)
        workbench.rememberSession(original)

        val checkStarted = CompletableDeferred<Unit>()
        val resumeCheck = CompletableDeferred<Unit>()
        val repository = object : WorkspaceRepository by workspace {
            override suspend fun readSnapshot(): WorkspaceSnapshot {
                checkStarted.complete(Unit)
                resumeCheck.await()
                return workspace.readSnapshot()
            }
        }
        val agent = newCoordinator(repository)
        assertEquals(original, readySession(agent))
        val before = chats.recentMessages(original)
        server.enqueue(prepareActions("[]", "conversation"))
        server.enqueue(stream(frame("今天先检查材料。", finished = true) + DONE))

        val newSession = try {
            withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("", optimize = true)) }
            withTimeout(WAIT) { checkStarted.await() }
            assertEquals(before, chats.recentMessages(original))
            withContext(Dispatchers.Main.immediate) { agent.newSession() }
            val active = withTimeout(WAIT) { requireNotNull(agent.activeSessionId.first { it != null && it != original }) }
            assertEquals(original, agent.running.value?.sessionId)
            val retained = chats.sessions.first()
            assertEquals(1_000, retained.size)
            assertEquals(active, retained.first().id)
            assertEquals("尚未发送的草稿", retained.firstOrNull { it.id == original }?.draft)
            assertTrue(retained.none { it.id == evicted })
            assertTrue(chats.recentMessages(evicted).isEmpty())
            active
        } finally {
            resumeCheck.complete(Unit)
        }
        idle(agent)

        assertTrue(chats.recentMessages(newSession).isEmpty())
        assertEquals(newSession, agent.activeSessionId.value)
        val messages = chats.recentMessages(original)
        assertEquals(before, messages.dropLast(2))
        assertEquals(listOf("帮我优化今天的安排", "今天先检查材料。"), messages.takeLast(2).map { it.text })
        assertEquals(card, chats.cards(original).first().single())
        val latest = chats.sessions.first().first()
        assertEquals(original, latest.id)
        assertEquals("尚未发送的草稿", latest.draft)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun optimizeKeepsDraftAndOnlySendsWhenTodayHasWork() = runBlocking {
        val today = calendar.today()
        val edit = TaskEdit(null, "整理演示资料", "", null, today.minusDays(1), today.plusDays(1), emptyList())
        assertEquals(TaskResult.Saved, workspace.editTask(edit))
        val task = workspace.readSnapshot().tasks.single { it.id == edit.newTaskId }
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

        val completed = workspace.readSnapshot().tasks.single { it.id == task.id }
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(TaskReference(completed.id, completed.version), false))
        server.enqueue(prepareActions("[]", "conversation"))
        server.enqueue(stream(frame("今天可以先整理演示资料。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("", optimize = true)) }
        idle(agent)
        val payload = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8()
        assertTrue(payload.contains("整理演示资料"))
        assertEquals("帮我优化今天的安排", chats.recentMessages(session).first().text)
        assertEquals(RequestState.Completed.name, chats.recentMessages(session).last().state)
        assertEquals(draft, chats.sessions.first().single { it.id == session }.draft)
    }

    @Test
    fun asksForYesterdaysUnfinishedArrangementsWithoutAddingWorkToToday() = runBlocking {
        val today = calendar.today()
        val yesterday = today.minusDays(1)
        localZone = ZoneId.of("Pacific/Pago_Pago")
        assertEquals(yesterday, calendar.today())
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "准备报告", "还需要核对来源再写结论。", null, null, null, listOf("核对图表"),
            newTaskId = "report", stepIds = listOf("figures"),
        )))
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "归档资料", "", null, null, null, emptyList(), newTaskId = "archive",
        )))
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "提交表单", "", null, null, null, emptyList(), newTaskId = "submitted",
        )))
        val initial = workspace.readSnapshot()
        val arrange = AgentCommands.decodeActions("""
            [{"type":"adjustTask","mode":"direct","taskId":"figures",
              "arrangements":[{"target":{"date":"$yesterday","scope":"核对上期的两张图表"}}]},
             {"type":"adjustTask","mode":"direct","taskId":"archive",
              "arrangements":[{"target":{"date":"$yesterday","scope":"归档原文件"}}]},
             {"type":"adjustTask","mode":"direct","taskId":"submitted",
              "arrangements":[{"target":{"date":"$yesterday","scope":"检查并提交表单"}}]}]
        """.trimIndent())
        database.withTransaction {
            workspace.applyCommands(arrange, yesterday, AgentCommands.guard(initial, arrange, yesterday), true, "past-arrangements")
        }
        val archive = initial.tasks.single { it.id == "archive" }
        val submitted = initial.tasks.single { it.id == "submitted" }
        assertEquals(TaskResult.Saved, workspace.changeToday(archive.reference, yesterday, TodayAction.Defer))
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(submitted.reference, true))
        val before = workspace.readSnapshot()
        localZone = ZoneOffset.UTC

        val agent = newCoordinator()
        val session = readySession(agent)
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("", optimize = true)) }
        idle(agent)
        assertEquals("今天没有待推进的安排或符合日期的近期任务", agent.error.value)
        assertEquals(0, server.requestCount)
        assertTrue(chats.recentMessages(session).isEmpty())

        server.enqueue(stream(toolFrame("readPastUnfinishedArrangements", """{"date":"$yesterday"}""") + DONE))
        server.enqueue(stream(toolFrame("readTask", """{"taskId":"figures"}""") + DONE))
        server.enqueue(prepareActions("""
            [{"type":"adjustTask","mode":"proposal","taskId":"figures","reason":"接续昨天的工作",
              "arrangements":[{"target":{"date":"$today","scope":"核对上期的两张图表"}}]}]
        """.trimIndent()))
        server.enqueue(prepareActions("[]", "conversation"))
        server.enqueue(stream(frame("昨天还剩核对两张图表。可以先核实第一张的来源。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("昨天还有什么没做完？我想接着做。")) }

        fun nextRequest() = Json.parseToJsonElement(
            requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8(),
        ).jsonObject
        fun JsonObject.receipt() = Json.parseToJsonElement(
            getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonPrimitive.content,
        ).jsonObject

        val prompt = nextRequest().getValue("messages").jsonArray.first().jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(prompt.contains("历史待处理安排 1 项"))
        assertFalse(prompt.contains("核对上期的两张图表"))
        val result = nextRequest().receipt()
        val entry = result.getValue("arrangements").jsonArray.single().jsonObject
        assertEquals("figures", entry.getValue("taskId").jsonPrimitive.content)
        assertEquals("report", entry.getValue("parentId").jsonPrimitive.content)
        assertEquals("核对图表", entry.getValue("title").jsonPrimitive.content)
        assertEquals(yesterday.toString(), entry.getValue("date").jsonPrimitive.content)
        assertEquals("核对上期的两张图表", entry.getValue("scope").jsonPrimitive.content)
        assertEquals(JsonPrimitive(false), result["hasMore"])
        val task = nextRequest().receipt().getValue("task").jsonObject
        assertEquals("figures", task.getValue("id").jsonPrimitive.content)
        assertEquals(JsonPrimitive(false), task["done"])
        val rejected = nextRequest().receipt()
        assertEquals(JsonPrimitive(false), rejected["ok"])
        assertEquals("请先查询今日范围之外的可用任务", rejected.getValue("reason").jsonPrimitive.content)
        assertEquals(JsonPrimitive(true), nextRequest().receipt()["ok"])
        idle(agent)
        assertNull(agent.error.value)
        assertEquals(before, workspace.readSnapshot())
        assertTrue(chats.cards(session).first().isEmpty())
    }

    @Test
    fun taskDraftIsSessionLocalAndPersistsUntilItsTaskIsCreated() = runBlocking {
        val due = calendar.today().plusDays(2)
        val agent = newCoordinator()
        val session = readySession(agent)

        fun nextMessages() = Json.parseToJsonElement(
            requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8(),
        ).jsonObject.getValue("messages").jsonArray

        suspend fun sendTurn(
            coordinator: AgentCoordinator, input: String, memory: String? = null, actions: String = "[]", complete: Boolean = true,
        ): String {
            val intent = if (actions == "[]") "conversation" else "changes"
            server.enqueue(stream(prepareFrame(actions, intent, memory) + DONE))
            server.enqueue(if (complete) stream(frame("收到。", finished = true) + DONE) else stream(endFrame("length")))
            withContext(Dispatchers.Main.immediate) { assertTrue(coordinator.send(input)) }
            val prompt = nextMessages().first().jsonObject.getValue("content").jsonPrimitive.content
            val receipt = nextMessages().last().jsonObject.getValue("content").jsonPrimitive.content
            assertEquals(receipt, "true", Json.parseToJsonElement(receipt).jsonObject["ok"]?.jsonPrimitive?.content)
            idle(coordinator)
            val state = chats.recentMessages(requireNotNull(coordinator.activeSessionId.value))
                .last { it.role == "User" }.state
            assertEquals(if (complete) RequestState.Completed.name else RequestState.Failed.name, state)
            return prompt
        }

        sendTurn(agent, "我可能要做一个组内演示，先想一想。", """
            {"summary":"先讨论演示","taskDraft":{"title":"准备演示","description":"面向组内同事"}}
        """.trimIndent())
        assertTrue(database.taskDao().readWorkspace().isEmpty())
        assertEquals("面向组内同事", chats.memory(session).taskDraft?.description)

        sendTurn(agent, "更正一下，面向客户，周五交。仍先讨论。", """
            {"summary":"更正受众和截止","taskDraft":{"title":"准备演示","description":"面向客户","expectedDate":"$due"}}
        """.trimIndent())
        val corrected = chats.memory(session)
        assertEquals("面向客户", corrected.taskDraft?.description)
        assertEquals(due.toString(), corrected.taskDraft?.expectedDate)
        sendTurn(agent, "再看看有什么要补的。", """{"summary":"未完成的摘要","taskDraft":null}""", complete = false)
        assertEquals(corrected, chats.memory(session))

        val other = chats.newSession().id
        withContext(Dispatchers.Main.immediate) { agent.select(other) }
        val unrelatedPrompt = sendTurn(agent, "讨论另一个想法。", """{"taskDraft":{"title":"整理材料"}}""")
        assertFalse(unrelatedPrompt.contains("准备演示"))
        sendTurn(agent, "这件事先放弃。", """{"taskDraft":null}""")
        assertNull(chats.memory(other).taskDraft)
        assertEquals(corrected, chats.memory(session))
        assertTrue(database.taskDao().readWorkspace().isEmpty())

        withContext(Dispatchers.Main.immediate) { agent.select(session) }
        requireNotNull(coordinatorScope.coroutineContext[Job]).children.toList().forEach { it.cancelAndJoin() }
        workspaceScope.coroutineContext[Job]?.cancelAndJoin()
        database.close()
        openDatabase()
        val reopened = newCoordinator()
        assertEquals(session, readySession(reopened))
        assertEquals(corrected, chats.memory(session))

        val resumedPrompt = sendTurn(reopened, "现在把刚才讨论的演示记为任务。", actions = """
            [{"type":"createTask","mode":"direct","title":"准备演示",
              "patch":{"description":"面向客户","expectedDate":"$due"}}]
        """.trimIndent())
        assertTrue(resumedPrompt.contains("当前待创建任务"))
        assertTrue(resumedPrompt.contains("面向客户"))
        assertFalse(resumedPrompt.contains("面向组内同事"))
        val task = database.taskDao().readWorkspace().single()
        assertEquals("准备演示", task.task.title)
        assertEquals("面向客户", task.task.description)
        assertEquals(due.toString(), task.task.expectedEnd)
        assertTrue(task.arrangements.isEmpty())
        assertNull(chats.memory(session).taskDraft)
        assertEquals(corrected.summary, chats.memory(session).summary)
    }

    @Test
    fun recordsNarrowsAndResumesReportAcrossSevenTurns() = runBlocking {
        workspaceScope.coroutineContext[Job]?.cancelAndJoin()
        database.close()
        calendar = WorkspaceCalendar(Clock.fixed(Instant.parse("2026-11-16T10:00:00Z"), ZoneOffset.UTC)) { localZone }
        openDatabase()
        val today = calendar.today()
        val due = today.plusDays(4)
        val agent = newCoordinator()
        val session = readySession(agent)

        fun nextMessages() = Json.parseToJsonElement(
            requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8(),
        ).jsonObject.getValue("messages").jsonArray

        suspend fun sendTurn(
            coordinator: AgentCoordinator, input: String, actions: String, answer: String, intent: String = "changes",
        ): String {
            server.enqueue(prepareActions(actions, intent))
            server.enqueue(stream(frame(answer, finished = true) + DONE))
            withContext(Dispatchers.Main.immediate) { assertTrue(coordinator.send(input)) }
            val prompt = nextMessages().first().jsonObject.getValue("content").jsonPrimitive.content
            val receipt = nextMessages().last().jsonObject.getValue("content").jsonPrimitive.content
            assertEquals("$input $receipt", "true", Json.parseToJsonElement(receipt).jsonObject["ok"]?.jsonPrimitive?.content)
            idle(coordinator)
            assertNull(coordinator.error.value)
            return prompt
        }

        sendTurn(agent, "我想把报告往前推一点，但不知道从哪开始。", "[]",
            "报告给谁看？你目前手边有哪些材料？", intent = "conversation")
        assertTrue(workspace.readSnapshot().tasks.isEmpty())

        sendTurn(agent, "是给组内讨论的复盘，周五下午交。材料已齐，还没提纲。今天只有一小时。记下来，再建议今天做什么。", """
            [{"type":"createTask","mode":"direct","title":"项目复盘报告","ref":"new-report",
              "patch":{"description":"组内讨论用，周五下午交。材料已齐，尚无提纲。","expectedDate":"$due"}},
             {"type":"split","mode":"proposal","taskId":"new-report","reason":"先检查已有材料",
              "steps":[{"title":"整理完整提纲"},{"title":"核对数据依据","todayScope":"核对两条现有数据依据"}]}]
        """.trimIndent(), "报告已记录。建议拆成提纲和数据核对，今天先核对两条数据。")

        val saved = database.taskDao().readWorkspace().single()
        val card = chats.cards(session).first().single()
        assertEquals(saved.task.id, card.taskId)
        assertEquals(due.toString(), saved.task.expectedEnd)
        assertTrue(saved.arrangements.isEmpty())
        assertEquals(CardStatus.Pending.name, card.status)
        assertTrue(card.scope.contains("安排到 $today · 核对两条现有数据依据"))

        // Hold the observed snapshot at the original task while the next turns commit to Room.
        withTimeout(WAIT) { workspace.snapshot.first { state -> state.tasks.any { it.id == saved.task.id } } }
        workspaceScope.coroutineContext[Job]?.cancelAndJoin()
        sendTurn(agent, "按拆分建步骤；今天只安排整理提纲，其他步骤先不安排。", """
            [{"type":"split","mode":"direct","taskId":"${saved.task.id}",
              "steps":[{"title":"整理完整提纲","todayScope":"根据材料整理完整提纲"},{"title":"核对数据依据"}]}]
        """.trimIndent(), "已添加两个步骤，今天只安排整理提纲。")
        val outline = workspace.readSnapshot().tasks.single { it.title == "整理完整提纲" }
        assertEquals(TaskResult.Saved, workspace.changeToday(outline.reference, today, TodayAction.Focus))
        val beforeNarrowing = workspace.readSnapshot()
        val original = beforeNarrowing.arrangements.single()
        assertEquals(outline.id, original.taskId)
        assertEquals("根据材料整理完整提纲", original.scope)
        assertTrue(original.focused)
        assertEquals(listOf(saved.task.id), workspace.snapshot.value.tasks.map { it.id })

        sendTurn(agent, "打开材料看了二十分钟，还是不知道怎么组织。", "[]",
            "可以先列三个组内讨论需要回答的问题。", intent = "conversation")
        assertEquals(beforeNarrowing, workspace.readSnapshot())
        sendTurn(agent, "我先列三个讨论问题，今天的范围就改成这个。", """
            [{"type":"split","mode":"direct","taskId":"${outline.id}","replaceToday":true,
              "steps":[{"title":"列三个讨论问题","todayScope":"列出三个已有材料可回答的问题"}]}]
        """.trimIndent(), "今日已改为列三个讨论问题，完整提纲继续保留。")
        val narrowedRows = database.taskDao().readWorkspace()
        val questions = narrowedRows.single { it.task.title == "列三个讨论问题" }
        assertEquals(outline.id, questions.task.parentId)
        val onlyArrangement = narrowedRows.flatMap { it.arrangements }.single()
        assertEquals(questions.task.id, onlyArrangement.taskId)
        assertEquals(today.toString(), onlyArrangement.date)
        assertEquals(original.position, onlyArrangement.position)
        assertTrue(onlyArrangement.focused)

        val stopPoint = "三个讨论问题已列出。下次把三个问题归入提纲各节，完整提纲还没做。"
        sendTurn(agent, "三个问题已列出，提纲没做，记一下停点。", """
            [{"type":"setTaskDone","mode":"direct","taskId":"${questions.task.id}","done":true},
             {"type":"adjustTask","mode":"direct","taskId":"${saved.task.id}",
              "patch":{"description":"${saved.task.description}$stopPoint"}}]
        """.trimIndent(), "已记录停点，完整提纲仍待完成。")

        requireNotNull(coordinatorScope.coroutineContext[Job]).children.toList().forEach { it.cancelAndJoin() }
        database.close()
        calendar = WorkspaceCalendar(Clock.fixed(Instant.parse("2026-11-17T10:00:00Z"), ZoneOffset.UTC)) { localZone }
        assertEquals(today.plusDays(1), calendar.today())
        openDatabase()
        val reopened = newCoordinator()
        assertEquals(session, readySession(reopened))

        val prompt = sendTurn(reopened, "继续昨天的报告。", "[]",
            "三个问题已经列出。可以先把它们放进提纲各节。", intent = "conversation")
        assertTrue(prompt.contains(stopPoint))
        assertTrue(prompt.contains("整理完整提纲 · 未完成"))
        assertTrue(prompt.contains("记录完成 $today"))
        assertTrue(prompt.substringAfter("相关历史安排（原日期与范围）").contains("$today · 列三个讨论问题 · ${onlyArrangement.scope}"))
        assertFalse(prompt.substringAfter("当天安排").substringBefore("预计日期覆盖今天").contains(questions.task.id))
        val persisted = database.taskDao().readWorkspace()
        assertEquals(4, persisted.size)
        assertEquals(4, persisted.single { it.task.id == questions.task.id }.task.progress)
        assertEquals(today.toString(), persisted.single { it.task.id == questions.task.id }.task.completedOn)
        assertEquals(0, persisted.single { it.task.title == "整理完整提纲" }.task.progress)
        assertEquals(0, persisted.single { it.task.title == "核对数据依据" }.task.progress)
        assertEquals(0, persisted.single { it.task.id == saved.task.id }.task.progress)
        assertEquals(due.toString(), persisted.single { it.task.id == saved.task.id }.task.expectedEnd)
        assertEquals(listOf(onlyArrangement), persisted.flatMap { it.arrangements })
        assertEquals(CardStatus.Pending.name, chats.cards(session).first().single().status)
        assertEquals(14, chats.recentMessages(session, 20).size)
    }

    @Test
    fun finishingTodaysOutlineRecordsTheStopPointWithoutCompletingTheReport() = runBlocking {
        val today = calendar.today()
        val due = today.plusDays(2)
        val reportId = "report"
        val outlineId = "outline"
        val conditions = "完成条件为核验数据、写正文、审核并提交。"
        val stopPoint = "今日提纲已经完成。数据核验、正文、审核和提交仍待完成。下次从核验数据开始。"
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "提交报告", conditions, null, null, due, listOf("整理材料", "提纲"),
            newTaskId = reportId, stepIds = listOf("materials", outlineId),
        )))
        val steps = workspace.readSnapshot().tasks.filter { it.parentId == reportId }
        val outline = steps.single { it.id == outlineId }
        assertEquals(TaskResult.Saved, workspace.changeToday(outline.reference, today, TodayAction.Enqueue))
        for (step in steps) {
            assertEquals(TaskResult.Saved, workspace.setTaskCompleted(step.reference, true))
        }
        val before = workspace.readSnapshot()
        val agent = newCoordinator()
        val session = readySession(agent)

        fun nextMessages() = Json.parseToJsonElement(
            requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8(),
        ).jsonObject.getValue("messages").jsonArray

        val reportAction = """[{"type":"adjustTask","mode":"direct","taskId":"$reportId",
            "patch":{"description":${JsonPrimitive("$conditions\n$stopPoint")}}}]""".trimIndent()
        server.enqueue(stream(toolFrame("readTask", """{"taskId":"$reportId"}""") + DONE))
        server.enqueue(prepareActions(reportAction))
        server.enqueue(stream(frame("提纲已经完成，我记下了停点。下次可以先核验数据。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("今天提纲搞定了，其他还没弄，先停这里。")) }

        val prompt = nextMessages().first().jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(prompt.contains("提交报告 · 未完成 · 进度 98%"))
        assertTrue(prompt.substringAfter("今日已完成").contains("提纲 · 已完成"))
        val receipt = Json.parseToJsonElement(nextMessages().last().jsonObject.getValue("content").jsonPrimitive.content).jsonObject
        val parent = receipt.getValue("task").jsonObject
        assertEquals(JsonPrimitive(false), parent["done"])
        assertEquals(98, parent.getValue("progressPercent").jsonPrimitive.int)
        assertTrue(receipt.getValue("steps").jsonArray.all { it.jsonObject["done"] == JsonPrimitive(true) })
        val arrangement = receipt.getValue("arrangements").jsonArray.single().jsonObject
        assertEquals(outlineId, arrangement.getValue("taskId").jsonPrimitive.content)
        assertEquals("completed", arrangement.getValue("todayState").jsonPrimitive.content)
        val prepared = Json.parseToJsonElement(nextMessages().last().jsonObject.getValue("content").jsonPrimitive.content).jsonObject
        assertEquals("true", prepared.getValue("ok").jsonPrimitive.content)
        idle(agent)
        assertNull(agent.error.value)

        val saved = workspace.readSnapshot()
        assertEquals(before.arrangements, saved.arrangements)
        assertEquals(before.ordinaryCompletedOn, saved.ordinaryCompletedOn)
        assertEquals(3, saved.tasks.size)
        assertEquals(before.tasks.filter { it.id != reportId }, saved.tasks.filter { it.id != reportId })
        val report = saved.tasks.single { it.id == reportId }
        assertFalse(report.done)
        assertEquals(due, report.expectedEnd)
        assertEquals("$conditions\n$stopPoint", report.description)
        assertTrue(chats.cards(session).first().isEmpty())

        requireNotNull(coordinatorScope.coroutineContext[Job]).children.toList().forEach { it.cancelAndJoin() }
        workspaceScope.coroutineContext[Job]?.cancelAndJoin()
        database.close()
        val tomorrow = today.plusDays(1)
        calendar = WorkspaceCalendar(Clock.fixed(tomorrow.atTime(10, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)) { localZone }
        openDatabase()
        val reopened = newCoordinator()
        assertEquals(session, readySession(reopened))

        server.enqueue(prepareActions("[]", "conversation"))
        server.enqueue(stream(frame("接着核验数据，提纲昨天已完成。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(reopened.send("接着做这个报告。")) }
        val resumedPrompt = nextMessages().first().jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(resumedPrompt.contains(stopPoint))
        assertTrue(resumedPrompt.contains("$today · 提纲 · 提纲"))
        assertTrue(resumedPrompt.contains("提交报告 · 未完成"))
        nextMessages()
        idle(reopened)
        assertNull(reopened.error.value)
        assertEquals(saved, workspace.readSnapshot())
    }

    @Test
    fun frequencyCardShowsItsRulesAndTodaysSkipBeforeAcceptingOverHttps() = runBlocking {
        val today = calendar.today()
        val yesterday = today.minusDays(1)
        val next = today.plusDays(2)
        val id = "stretch"
        val daily = RepeatRule(RepeatFrequency.Daily)
        val mondayAndFriday = RepeatRule(RepeatFrequency.Weekly, setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY))
        val wednesdayAndFriday = RepeatRule(RepeatFrequency.Weekly, setOf(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
        val agent = newCoordinator()
        val session = readySession(agent)

        suspend fun sendTurn(input: String, actions: String): JsonObject {
            server.enqueue(prepareActions(actions))
            server.enqueue(stream(frame("已查看重复任务和本轮结果。", finished = true) + DONE))
            withContext(Dispatchers.Main.immediate) { assertTrue(agent.send(input)) }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            val request = Json.parseToJsonElement(
                requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8(),
            ).jsonObject
            val content = request.getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonPrimitive.content
            val result = Json.parseToJsonElement(content).jsonObject
            assertEquals(JsonPrimitive(true), result["ok"])
            idle(agent)
            assertNull(agent.error.value)
            return result
        }

        localZone = ZoneId.of("Pacific/Pago_Pago")
        assertEquals(yesterday, calendar.today())
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "拉伸", "每次五分钟", null, null, null, emptyList(), newTaskId = id, repeatRule = daily,
        )))
        val task = workspace.readSnapshot().tasks.single()
        assertEquals(TaskResult.Saved, workspace.setTaskCompleted(task.reference, true, yesterday))
        localZone = ZoneOffset.UTC
        assertEquals(TaskResult.Saved, workspace.setProgress(task.reference, 2, today))
        val original = workspace.readSnapshot()
        val end = next.plusDays(2)
        val alternative = sendTurn("先给我看只从周五到周日每天拉伸的方案。", """
            [{"type":"updateRecurrence","mode":"proposal","taskId":"$id","reason":"缩短练习周期",
              "rule":{"frequency":"range","start":"$next","end":"$end"}}]
        """.trimIndent()).getValue("proposals").jsonArray.single().jsonObject
        val alternativeCard = chats.cards(session).first().single()
        assertEquals(alternative.getValue("scope").jsonPrimitive.content, alternativeCard.scope)
        assertTrue(alternativeCard.scope.contains("重复规则 每天 → $next 至 $end，每天一次"))
        assertTrue(alternativeCard.scope.contains("$today 无应做轮次"))
        assertTrue(alternativeCard.scope.contains("下次 $next"))
        assertEquals(original, workspace.readSnapshot())
        chats.decideCard(alternativeCard.id, accept = false)
        assertEquals(CardStatus.Rejected.name, database.chatDao().card(alternativeCard.id)?.status)
        assertEquals(original, workspace.readSnapshot())

        sendTurn("今天先跳过拉伸，以后每周一和周五做。", """
            [{"type":"skipOccurrence","mode":"direct","taskId":"$id","dueDate":"$today"},
             {"type":"updateRecurrence","mode":"direct","taskId":"$id","rule":{"frequency":"weekly","weekdays":[1,5]}}]
        """.trimIndent())
        val skipped = workspace.readSnapshot()
        assertEquals(mondayAndFriday, skipped.tasks.single().repeatSchedule?.rule)
        val skippedToday = skipped.repeatEvents.single { it.due == today }
        assertEquals(2, skippedToday.progress)
        assertTrue(skippedToday.skipped)
        assertEquals(Arrangement(today, id, 0, "拉伸"), skipped.arrangements.single())
        assertTrue(RepeatPlan(skipped.tasks, skipped.repeatEvents, skipped.arrangements, today).displayedArrangements().isEmpty())

        val result = sendTurn("先给我看改为每周三、周五的方案。", """
            [{"type":"updateRecurrence","mode":"proposal","taskId":"$id","reason":"把周三加回拉伸日",
              "rule":{"frequency":"weekly","weekdays":[3,5]}}]
        """.trimIndent())
        val proposed = result.getValue("proposals").jsonArray.single().jsonObject
        val card = chats.cards(session).first().last()
        assertEquals(CardStatus.Pending.name, card.status)
        assertEquals(proposed.getValue("scope").jsonPrimitive.content, card.scope)
        assertTrue(card.scope.contains("重复规则 周一、周五 → 周三、周五"))
        assertTrue(card.scope.contains("$today 已跳过"))
        assertTrue(card.scope.contains("下次 $next"))
        assertEquals(skipped, workspace.readSnapshot())

        chats.decideCard(card.id, accept = true)
        val accepted = workspace.readSnapshot()
        assertEquals(CardStatus.Accepted.name, database.chatDao().card(card.id)?.status)
        val updated = accepted.tasks.single()
        assertEquals(wednesdayAndFriday, updated.repeatSchedule?.rule)
        assertEquals(skipped.repeatEvents, accepted.repeatEvents)
        assertEquals(skipped.arrangements, accepted.arrangements)
        val after = RepeatPlan(accepted.tasks, accepted.repeatEvents, accepted.arrangements, today)
        assertTrue(after.displayedArrangements().isEmpty())
        assertTrue(after.status(updated)!!.directlySkipped)
        assertEquals(2, after.status(updated)?.progress)
        val completed = after.completed(id).single()
        assertEquals(yesterday, completed.due)
        assertEquals(yesterday, completed.completedOn)

        val repeated = sendTurn("频率还是每周三和周五。也给我看同频率的方案。", """
            [{"type":"updateRecurrence","mode":"direct","taskId":"$id","rule":{"frequency":"weekly","weekdays":[3,5]}},
             {"type":"updateRecurrence","mode":"proposal","taskId":"$id","reason":"核对相同频率",
              "rule":{"frequency":"weekly","weekdays":[5,3]}}]
        """.trimIndent())
        assertEquals(JsonPrimitive(false), repeated.getValue("directResults").jsonArray.single().jsonObject["changed"])
        assertNull(repeated["proposals"])
        assertEquals(accepted, workspace.readSnapshot())
        assertEquals(listOf(alternativeCard.id, card.id), chats.cards(session).first().map { it.id })
    }

    @Test
    fun confirmsOnlyStepsThenAcceptsTheRemainingPlanOverHttps() = runBlocking {
        val today = calendar.today()
        val tomorrow = today.plusDays(1)
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, "报告", "", null, null, today, emptyList(), newTaskId = "report"),
        ))
        val report = withTimeout(WAIT) { workspace.snapshot.first { it.tasks.isNotEmpty() }.tasks.single() }
        assertEquals(TaskResult.Saved, workspace.changeToday(report.reference, today, TodayAction.Enqueue))
        val original = withTimeout(WAIT) { workspace.snapshot.first { it.arrangements.isNotEmpty() } }
        val agent = newCoordinator()
        val session = readySession(agent)
        server.enqueue(prepareActions("""
            [{"type":"split","mode":"proposal","taskId":"report","reason":"先整理图表",
              "steps":[{"title":"核对图表","description":"已核对两张图","todayScope":"核对两张图"},{"title":"写结论"}]},
             {"type":"adjustTask","mode":"proposal","taskId":"report","reason":"先整理图表",
              "patch":{"expectedDate":"$tomorrow"}}]
        """.trimIndent()))
        server.enqueue(stream(frame("建议先核对图表。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("请先给我一个方案")) }
        idle(agent)
        val card = chats.cards(session).first().single()
        assertEquals(CardStatus.Pending.name, card.status)
        assertEquals(original, workspace.snapshot.value)
        repeat(2) { assertNotNull(server.takeRequest(1, TimeUnit.SECONDS)) }

        server.enqueue(prepareActions("""
            [{"type":"adjustTask","mode":"direct","taskId":"核对图表",
              "arrangements":[{"target":{"date":"$today","scope":"核对两张图"}}]}]
        """.trimIndent()))
        server.enqueue(prepareActions("[]", intent = "conversation"))
        server.enqueue(stream(frame("这一步还没建立。要先把它添加为报告的步骤吗？", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("只把还没建立的核对图表排到今天。")) }
        idle(agent)
        assertNull(agent.error.value)
        assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        val dependencyPayload = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)).body.readUtf8()
        val dependencyMessage = Json.parseToJsonElement(dependencyPayload).jsonObject.getValue("messages").jsonArray.last().jsonObject
        val dependency = Json.parseToJsonElement(dependencyMessage.getValue("content").jsonPrimitive.content).jsonObject
        assertEquals(JsonPrimitive(false), dependency["ok"])
        assertEquals(TaskError.Missing.name, dependency.getValue("reason").jsonPrimitive.content)
        assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals(original, workspace.readSnapshot())
        assertEquals(card, database.chatDao().card(card.id))

        fun resolve(decision: String) = prepareActions("""
            [{"type":"resolve","mode":"direct","proposalId":"${card.messageId}","cardIds":["${card.id}"],"decision":"$decision"}]
        """.trimIndent())

        server.enqueue(resolve("acceptStepsOnly"))
        server.enqueue(stream(frame("已加入步骤，安排仍待确认。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("只按建议拆分步骤，先别安排")) }
        idle(agent)
        val residual = chats.cards(session).first().single()
        assertEquals(card.id, residual.id)
        assertEquals(CardStatus.Pending.name, residual.status)
        assertTrue(residual.scope.contains("已添加步骤 核对图表、写结论"))
        assertTrue(residual.scope.contains("核对图表\n新安排 $today · 核对两张图"))
        assertTrue(residual.scope.contains("报告\n预计结束 $today → $tomorrow"))
        val rows = database.taskDao().readWorkspace()
        assertEquals(setOf("报告", "核对图表", "写结论"), rows.map { it.task.title }.toSet())
        assertEquals("已核对两张图", rows.single { it.task.title == "核对图表" }.task.description)
        assertEquals(listOf("report"), rows.flatMap { it.arrangements }.map { it.taskId })
        assertEquals(today.toString(), rows.single { it.task.id == "report" }.task.expectedEnd)

        assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        val finalPayload = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)).body.readUtf8()
        val toolMessage = Json.parseToJsonElement(finalPayload).jsonObject.getValue("messages").jsonArray.last().jsonObject
        val result = Json.parseToJsonElement(toolMessage.getValue("content").jsonPrimitive.content).jsonObject
        val receipt = result.getValue("stepsOnly").jsonArray.single().jsonObject
        assertEquals(card.id, receipt.getValue("cardId").jsonPrimitive.content)
        assertEquals(listOf("核对图表", "写结论"), receipt.getValue("steps").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(2, receipt.getValue("remainingActions").jsonPrimitive.int)

        server.enqueue(resolve("accept"))
        server.enqueue(stream(frame("剩余安排已保存。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("接受余下的安排和预计结束日期调整")) }
        idle(agent)
        val accepted = chats.cards(session).first().single()
        assertEquals(CardStatus.Accepted.name, accepted.status)
        val updated = database.taskDao().readWorkspace()
        assertEquals(rows.map { it.task.id }, updated.map { it.task.id })
        assertEquals(tomorrow.toString(), updated.single { it.task.id == "report" }.task.expectedEnd)
        val arranged = updated.single { it.task.title == "核对图表" }.arrangements.single()
        assertEquals(today.toString(), arranged.date)
        assertEquals("核对两张图", arranged.scope)
        assertEquals("报告", updated.single { it.task.id == "report" }.arrangements.single().scope)
        assertEquals(9, server.requestCount)
    }

    @Test
    fun replanningReceivesTheRefusedCardAndMovesOnlyTheClarifiedTask() = runBlocking {
        val today = calendar.today()
        val tomorrow = today.plusDays(1)
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, "报告", "明天必须交完整初稿", null, null, tomorrow, emptyList(), newTaskId = "report"),
        ))
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, "英语", "练习英语面试", null, null, null, emptyList(), newTaskId = "english"),
        ))
        for (task in workspace.readSnapshot().tasks) {
            assertEquals(TaskResult.Saved, workspace.changeToday(task.reference, today, TodayAction.Enqueue))
        }
        val original = workspace.readSnapshot()
        val agent = newCoordinator()
        val session = readySession(agent)
        val other = chats.newSession().id
        val unrelated = requireNotNull(chats.beginTurn(other, "无关的旧会话", false, null))
        chats.commit(unrelated, PreparedTurn("另一个会话的结果。", adjustments = listOf(
            proposeArrangement(original, "english", "其他会话专有标题", today, "另一个会话的范围", "种子数据"),
        )))
        chats.decideCard(chats.cards(other).first().single().id, accept = false)

        suspend fun runTurn(input: String, answer: String, actions: String = "[]"): List<JsonObject> {
            server.enqueue(prepareActions(actions, if (actions == "[]") "conversation" else "changes"))
            server.enqueue(stream(frame(answer, finished = true) + DONE))
            withContext(Dispatchers.Main.immediate) { assertTrue(agent.send(input)) }
            idle(agent)
            val body = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8()
            requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals(answer, chats.recentMessages(session).last().text)
            return Json.parseToJsonElement(body).jsonObject.getValue("messages").jsonArray.map { it.jsonObject }
        }
        fun JsonObject.text() = getValue("content").jsonPrimitive.content
        fun moveEnglish(mode: String) = """
            [{"type":"adjustTask","mode":"$mode","taskId":"english","reason":"工作时段缩短",
            "arrangements":[{"fromDate":"$today","target":{"date":"$tomorrow"}}]}]
        """.trimIndent()

        runTurn("临时来了一个小时会议，今天只剩一小时了，重新看看。", "建议把英语改到明天。", moveEnglish("proposal"))
        val card = chats.cards(session).first().single()
        assertEquals(CardStatus.Pending.name, card.status)
        assertEquals(original, workspace.readSnapshot())

        withContext(Dispatchers.Main.immediate) { agent.decideCard(card.id, accept = false) }
        withTimeout(WAIT) { chats.cards(session).first { it.single().status == CardStatus.Rejected.name } }
        val correction = "英语今天必须保留二十分钟，是为了明天的面试。"
        val preview = requireNotNull(agent.previewContext(session, correction)).joinToString("")
        assertTrue(preview.contains("本会话近期调整结果\n英语 · 已拒绝\n${card.scope}"))
        assertFalse(preview.contains("其他会话专有标题"))
        assertEquals(2, server.requestCount)
        val request = runTurn(correction, "英语留二十分钟，报告先保住完整初稿的关键部分。")
        val system = request.first().text()
        assertTrue(system.contains("英语 · 已拒绝\n${card.scope}"))
        assertTrue(system.contains("明天必须交完整初稿"))
        assertFalse(system.contains("其他会话专有标题"))
        assertFalse(system.contains(card.id))
        assertEquals(correction, request.last().text())
        assertEquals(original, workspace.readSnapshot())

        val ambiguous = runTurn("那个放明天吧。", "你指的是英语还是报告？")
        assertTrue(ambiguous.first().text().contains("先核实指代"))
        assertEquals(original, workspace.readSnapshot())
        val clarified = runTurn("英语。", "英语已移到明天。", moveEnglish("direct"))
        assertTrue(clarified.first().text().contains("尚未执行请求"))
        assertTrue(clarified.any { it.text() == "你指的是英语还是报告？" })
        val updated = workspace.readSnapshot()
        val oldEnglish = original.arrangements.single { it.taskId == "english" }
        val movedEnglish = updated.arrangements.single { it.taskId == "english" }
        assertEquals(tomorrow, movedEnglish.date)
        assertEquals(oldEnglish.scope, movedEnglish.scope)
        assertEquals(original.arrangements.single { it.taskId == "report" }, updated.arrangements.single { it.taskId == "report" })
        assertEquals(original.tasks, updated.tasks)
        assertEquals(CardStatus.Rejected.name, chats.cards(session).first().single().status)
    }

    @Test
    fun conversationConfirmationFailsOnlyTheCardThatIsAlreadyStale() = runBlocking {
        val today = calendar.today()
        val tomorrow = today.plusDays(1)
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, "整理发票", "", null, null, today, emptyList(), newTaskId = "invoice"),
        ))
        assertEquals(TaskResult.Saved, workspace.editTask(
            TaskEdit(null, "备份资料", "", null, null, null, emptyList(), newTaskId = "backup"),
        ))
        val invoice = withTimeout(WAIT) { workspace.snapshot.first { it.tasks.size == 2 }.tasks.first { it.id == "invoice" } }
        assertEquals(TaskResult.Saved, workspace.changeToday(invoice.reference, today, TodayAction.Enqueue))
        val original = withTimeout(WAIT) { workspace.snapshot.first { it.arrangements.size == 1 } }
        val agent = newCoordinator()
        val session = readySession(agent)
        server.enqueue(prepareActions("""
            [{"type":"adjustTask","mode":"proposal","taskId":"invoice","reason":"给发票留出时间",
              "patch":{"expectedDate":"$tomorrow"},"arrangements":[{"fromDate":"$today","target":{"date":"$tomorrow"}}]},
             {"type":"adjustTask","mode":"proposal","taskId":"backup","reason":"补充材料范围",
              "patch":{"description":"仅备份工作资料"}}]
        """.trimIndent()))
        server.enqueue(stream(frame("有两项建议。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("请先给我建议")) }
        idle(agent)
        val cards = chats.cards(session).first()
        val invoiceCard = cards.single { it.taskId == "invoice" }
        val backupCard = cards.single { it.taskId == "backup" }
        val resolve = """{"type":"resolve","mode":"direct","proposalId":"${invoiceCard.messageId}","cardIds":["${invoiceCard.id}"],"decision":"accept"}"""

        server.enqueue(prepareActions("""
            [{"type":"adjustTask","mode":"direct","taskId":"invoice","patch":{"description":"本轮临时修改"}},$resolve]
        """.trimIndent()))
        server.enqueue(prepareActions("[]", intent = "conversation"))
        server.enqueue(stream(frame("需要分别处理这两项操作。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("修改说明并接受发票方案")) }
        idle(agent)
        assertEquals(invoiceCard, database.chatDao().card(invoiceCard.id))
        assertEquals(original, workspace.snapshot.value)
        assertEquals(5, server.requestCount)

        val removeSource = AgentCommands.decodeActions("""
            [{"type":"adjustTask","mode":"direct","taskId":"invoice","arrangements":[{"fromDate":"$today","target":null}]}]
        """.trimIndent())
        database.withTransaction {
            workspace.applyCommands(removeSource, today, AgentCommands.guard(original, removeSource, today), true, "remove-source")
        }
        withTimeout(WAIT) { workspace.snapshot.first { it.loaded && it.arrangements.isEmpty() } }
        val before = database.taskDao().readWorkspace()
        server.enqueue(prepareActions("""
            [{"type":"createTask","mode":"direct","title":"写周报"},$resolve]
        """.trimIndent()))
        server.enqueue(prepareActions("[]", intent = "conversation"))
        server.enqueue(stream(frame("原安排已不存在。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("接受发票方案，另建周报")) }
        idle(agent)

        val failed = requireNotNull(database.chatDao().card(invoiceCard.id))
        assertEquals(CardStatus.Failed.name, failed.status)
        assertEquals(TaskError.ArrangementSourceMissing.name, failed.error)
        assertEquals(backupCard, database.chatDao().card(backupCard.id))
        val messages = chats.recentMessages(session)
        val request = messages[messages.lastIndex - 1]
        assertEquals(RequestState.Completed.name, request.state)
        assertEquals("${request.id}-assistant", messages.last().id)
        assertEquals("原安排已不存在。", messages.last().text)
        assertEquals(before, database.taskDao().readWorkspace())
        assertEquals(8, server.requestCount)
    }

    @Test
    fun aStaleArrangementCardIsIdentifiedBeforeApplyingAnIndependentMove() = runBlocking {
        val today = calendar.today()
        val tomorrow = today.plusDays(1)
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "完整初稿", "", null, null, today, emptyList(), newTaskId = "report",
        )))
        assertEquals(TaskResult.Saved, workspace.editTask(TaskEdit(
            null, "英语", "", null, null, today, emptyList(), newTaskId = "english",
        )))
        val seeded = workspace.readSnapshot()
        val report = seeded.tasks.single { it.id == "report" }
        val english = seeded.tasks.single { it.id == "english" }
        assertEquals(TaskResult.Saved, workspace.changeToday(english.reference, today, TodayAction.Enqueue))
        val original = workspace.readSnapshot()
        val agent = newCoordinator()
        val session = readySession(agent)
        val suggestion = requireNotNull(chats.beginTurn(session, "请给两项建议", false, null))
        val move = """[{"type":"adjustTask","mode":"proposal","taskId":"english",
            "arrangements":[{"fromDate":"$today","target":{"date":"$tomorrow"}}]}]""".trimIndent()
        chats.commit(suggestion, PreparedTurn("报告可以先列提纲，英语可以移到明天。", listOf(
            proposeArrangement(original, report.id, report.title, today, "列提纲", "缩小报告范围"),
            Adjustment(english.id, english.title, today, "英语移到 $tomorrow", "腾出今天时间",
                commands = move, guard = AgentCommands.guard(original, AgentCommands.decodeActions(move), today)),
        )))
        val cards = chats.cards(session).first()
        val reportCard = cards.single { it.taskId == report.id }
        val englishCard = cards.single { it.taskId == english.id }
        assertEquals(TaskResult.Saved, workspace.changeToday(report.reference, today, TodayAction.Enqueue))
        val manual = workspace.readSnapshot()
        assertEquals(report.version, manual.tasks.single { it.id == report.id }.version)
        val reportArrangement = manual.arrangements.single { it.taskId == report.id }

        fun resolve(vararg cardIds: String) = prepareActions("""
            [{"type":"resolve","mode":"direct","proposalId":"${reportCard.messageId}",
              "cardIds":${JsonArray(cardIds.map(::JsonPrimitive))},"decision":"accept"}]
        """.trimIndent())
        fun nextMessages() = Json.parseToJsonElement(
            requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).body.readUtf8(),
        ).jsonObject.getValue("messages").jsonArray

        server.enqueue(resolve(reportCard.id, englishCard.id))
        server.enqueue(resolve(englishCard.id))
        server.enqueue(stream(frame("英语已移到明天。报告已有完整初稿安排，保留现有安排。", finished = true) + DONE))
        withContext(Dispatchers.Main.immediate) { assertTrue(agent.send("这两张建议都接受。")) }
        nextMessages()
        val conflict = Json.parseToJsonElement(nextMessages().last().jsonObject.getValue("content").jsonPrimitive.content).jsonObject
        assertEquals(JsonPrimitive(false), conflict["ok"])
        assertEquals(reportCard.id, conflict.getValue("cardId").jsonPrimitive.content)
        assertEquals(TaskError.ArrangementUnavailable.name, conflict.getValue("reason").jsonPrimitive.content)
        val accepted = Json.parseToJsonElement(nextMessages().last().jsonObject.getValue("content").jsonPrimitive.content).jsonObject
        assertEquals(JsonPrimitive(1), accepted["decisions"])
        idle(agent)
        assertNull(agent.error.value)

        val saved = workspace.readSnapshot()
        assertEquals(manual.tasks, saved.tasks)
        assertEquals(reportArrangement, saved.arrangements.single { it.taskId == report.id })
        assertEquals(tomorrow, saved.arrangements.single { it.taskId == english.id }.date)
        val stale = requireNotNull(database.chatDao().card(reportCard.id))
        assertEquals(CardStatus.Failed.name, stale.status)
        assertEquals(TaskError.ArrangementUnavailable.name, stale.error)
        assertEquals(CardStatus.Accepted.name, database.chatDao().card(englishCard.id)?.status)
        assertTrue(chats.recentMessages(session).takeLast(2).all { it.state == RequestState.Completed.name })
        chats.decideCard(englishCard.id, accept = true)
        assertEquals(saved, workspace.readSnapshot())
    }

    private fun openDatabase() {
        workspaceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        database = Room.databaseBuilder(context, PaceDatabase::class.java, databaseName).build()
        workspace = RoomWorkspace(database, calendar, workspaceScope)
        chats = RoomChatStore(database, workspace)
    }

    private suspend fun newCoordinator(repository: WorkspaceRepository = workspace, captureRequests: Boolean = false) =
        withContext(Dispatchers.Main.immediate) {
            AgentCoordinator(
                chats, repository, calendar, workbench,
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

    private fun prepareCreation() = prepareActions(CREATION_ACTIONS)

    private fun prepareActions(actions: String, intent: String = "changes") = stream(prepareFrame(actions, intent) + DONE)

    private fun prepareFrame(actions: String, intent: String = "changes", memory: String? = null): String {
        val memoryField = memory?.let { """, "memory":$it""" }.orEmpty()
        return toolFrame("prepareTurn", """{"intent":"$intent","actions":$actions$memoryField}""")
    }

    private fun toolFrame(name: String, arguments: String): String {
        val encoded = JsonPrimitive(arguments)
        val payload = """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$name","function":{"name":"$name","arguments":$encoded}}]}}]}"""
        return "data: $payload\n\n"
    }

    private fun frame(content: String, finished: Boolean = false): String {
        val reason = if (finished) ",\"finish_reason\":\"stop\"" else ""
        return """data: {"choices":[{"delta":{"content":${JsonPrimitive(content)}}$reason}]}""" + "\n\n"
    }

    private fun stream(body: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)

    // Keep the HTTP/1.1 body open after sending the complete SSE events.
    private fun openStream(body: String) = stream(body).setHeader("Content-Length", body.toByteArray().size + 1)

    private fun endFrame(reason: String) =
        """data: {"choices":[{"delta":{},"finish_reason":${JsonPrimitive(reason)}}]}""" + "\n\n"

    private companion object {
        const val WAIT = 10_000L
        const val DONE = "data: [DONE]\n\n"
        const val CREATION_ACTIONS = """[{"type":"createTask","mode":"direct","title":"写报告"}]"""
    }
}
