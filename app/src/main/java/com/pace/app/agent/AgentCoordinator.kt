package com.pace.app.agent

import android.database.sqlite.SQLiteException
import com.pace.app.data.MessageRow
import com.pace.app.data.ModelSettingsStore
import com.pace.app.data.RoomChatStore
import com.pace.app.data.SessionRow
import com.pace.app.data.WorkbenchPreferences
import com.pace.app.data.WorkspaceRepository
import com.pace.app.data.WorkspaceSnapshot
import com.pace.app.domain.WorkspaceCalendar
import com.pace.app.domain.InvalidTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val TurnTimeoutMillis = 120_000L
private const val PreviewChunkLength = 1_200

internal class AgentCoordinator(
    private val store: RoomChatStore,
    private val workspace: WorkspaceRepository,
    private val calendar: WorkspaceCalendar,
    private val workbench: WorkbenchPreferences,
    private val transport: ModelTransport,
    private val modelSettings: ModelSettingsStore,
    val allowFake: Boolean,
    private val scope: CoroutineScope,
    private val tools: AgentToolRunner = AgentToolRunner(),
    private val captureModelRequests: Boolean = false,
) {
    val modelConfiguration = modelSettings.settings
    private val active = MutableStateFlow<String?>(null)
    val activeSessionId = active.asStateFlow()
    private var storedSessions = emptyList<SessionRow>()
    private val draftEdits = mutableMapOf<String, DraftEdit>()
    private val sessionState = MutableStateFlow<List<SessionRow>>(emptyList())
    val sessions = sessionState.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val conversation = active.flatMapLatest { id ->
        if (id == null) flowOf(null)
        else combine(store.messages(id), store.cards(id)) { messages, cards -> Conversation(id, messages, cards) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val runningState = MutableStateFlow<RunningTurn?>(null)
    val running = runningState.asStateFlow()
    private val errorState = MutableStateFlow<String?>(null)
    val error = errorState.asStateFlow()
    private val capturedModelRequest = MutableStateFlow<ModelRequestPreview?>(null)
    val modelRequestPreview = capturedModelRequest.asStateFlow()
    private val sessionWrites = Mutex()
    private val deletingSessions = mutableSetOf<String>()
    private var turn: Job? = null
    var focusedTaskId: String? = null

    init {
        safely {
            store.sessions.collect { rows ->
                storedSessions = rows
                if (draftEdits.isNotEmpty()) draftEdits.keys.retainAll(rows.mapTo(mutableSetOf(), SessionRow::id))
                publishSessions()
            }
        }
        safely {
            sessionWrites.withLock {
                store.recoverInterruptedRequests()
                select(store.initialSession(workbench.lastSessionId()).id)
            }
        }
    }

    fun newSession() = safely {
        sessionWrites.withLock {
            // An optimize turn can be running before its user message reaches Room.
            val retained = runningState.value?.sessionId ?: active.value
            select(store.newSession(retainedSessionId = retained).id)
        }
    }

    fun select(id: String) {
        active.value = id
        workbench.rememberSession(id)
        errorState.value = null
    }

    fun deleteSession(id: String) {
        if (runningState.value?.sessionId == id) {
            errorState.value = "请先取消该对话正在生成的回复"
            return
        }
        if (!deletingSessions.add(id)) return
        safely {
            try {
                sessionWrites.withLock {
                    val replacement = store.deleteSession(id)
                    capturedModelRequest.update { it?.takeUnless { request -> request.sessionId == id } }
                    if (active.value == id) select(replacement.id)
                }
            } finally {
                deletingSessions.remove(id)
            }
        }
    }

    fun saveDraft(id: String, text: String) {
        if (id in deletingSessions) return
        setDraft(id, DraftEdit(text))
        safely { sessionWrites.withLock { store.saveDraft(id, text) } }
    }

    private fun setDraft(id: String, edit: DraftEdit?) {
        if (edit == null) draftEdits.remove(id) else draftEdits[id] = edit
        publishSessions()
    }

    private fun publishSessions() {
        // Room can emit an older draft while a newer edit is queued.
        sessionState.value = if (draftEdits.isEmpty()) storedSessions else storedSessions.map { row ->
            draftEdits[row.id]?.let { row.copy(draft = it.text) } ?: row
        }
    }

    fun decideCard(id: String, accept: Boolean) = safely { store.decideCard(id, accept) }

    fun cancel() {
        turn?.cancel()
    }

    private fun context(snapshot: WorkspaceSnapshot, focusedId: String?, query: String = "") =
        AgentContext(snapshot, calendar.now(), focusedId, workbench.energy.value, workbench.preference.value, query)

    suspend fun previewContext(sessionId: String, input: String): List<String>? {
        if (active.value != sessionId) return null
        val focus = focusedTaskId
        val draft = input.trim()
        return try {
            val preview = withContext(Dispatchers.Default) {
                val snapshot = workspace.readSnapshot()
                val conversation = store.context(sessionId, AgentConversationContext.MessageLimit - 1)
                    ?: return@withContext null
                buildString {
                    append(context(snapshot, focus, draft).text())
                    val memory = conversation.memory
                    if (memory.summary.isNotBlank()) {
                        appendLine("\n会话摘要")
                        appendLine(memory.summary)
                    }
                    memory.taskDraft?.let {
                        appendLine("\n待创建任务")
                        appendLine(it.title)
                        if (it.description.isNotBlank()) appendLine(it.description)
                        it.startDate?.let { date -> appendLine("预计开始 $date") }
                        it.expectedDate?.let { date -> appendLine("预计完成 $date") }
                    }
                    if (conversation.pending.isNotEmpty()) {
                        appendLine("\n待确认调整")
                        conversation.pending.forEach { appendLine("${it.taskTitle}\n${it.scope}") }
                    }
                    if (conversation.decided.isNotEmpty()) {
                        appendLine("\n本会话近期调整结果")
                        conversation.decided.forEach { appendLine(it.contextResult()) }
                    }
                    if (conversation.recent.isNotEmpty()) {
                        appendLine("\n本会话近期消息")
                        conversation.recent.forEach {
                            appendLine("${if (it.role == MessageRole.User.name) "你" else "Agent"} · ${it.text}")
                        }
                    }
                    if (draft.isNotEmpty()) {
                        appendLine("\n当前输入")
                        appendLine(draft)
                    }
                }.trimEnd().previewChunks()
            }
            preview?.takeIf { active.value == sessionId }
        } catch (_: SQLiteException) {
            null
        }
    }

    fun send(text: String, optimize: Boolean = false): Boolean {
        val sessionId = active.value ?: return false
        val message = if (optimize) "帮我优化今天的安排" else text.trim()
        if (message.isEmpty()) return false
        if (!modelConfiguration.value.hasKey && !allowFake) {
            errorState.value = "请先配置模型服务"
            return false
        }
        val focus = focusedTaskId
        val checkTodayWork: (suspend () -> Boolean)? = if (optimize) {
            { withContext(Dispatchers.Default) { context(workspace.readSnapshot(), focus).hasTodayWork } }
        } else null
        return launchTurn(sessionId, clearDraft = !optimize, checkTodayWork = checkTodayWork) {
            store.beginTurn(sessionId, message, optimize, focus).also {
                if (it == null) errorState.value = "该对话已删除"
            }
        }
    }

    fun retry(message: MessageRow) = launchTurn(message.sessionId) {
        store.retry(message).also {
            if (it == null) errorState.value = "只能重试该对话最后一条失败或已取消的请求"
        }
    }

    private fun launchTurn(
        sessionId: String,
        clearDraft: Boolean = false,
        checkTodayWork: (suspend () -> Boolean)? = null,
        open: suspend () -> MessageRow?,
    ): Boolean {
        if (turn != null || sessionId in deletingSessions || scope.coroutineContext[Job]?.isActive == false) return false
        errorState.value = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            turn = currentCoroutineContext().job
            runningState.value = RunningTurn(sessionId)
            val previousDraft = draftEdits[sessionId]
            val clearedDraft = if (clearDraft) DraftEdit("").also { setDraft(sessionId, it) } else null
            var request: MessageRow? = null
            try {
                if (checkTodayWork?.invoke() == false) {
                    errorState.value = "今天没有待推进的安排或符合日期的近期任务"
                    return@launch
                }
                withContext(NonCancellable) { sessionWrites.withLock { request = open() } }
                currentCoroutineContext().ensureActive()
                val current = request ?: return@launch
                val (snapshot, context) = withContext(Dispatchers.Default) {
                    val snapshot = workspace.readSnapshot()
                    snapshot to context(snapshot, current.focusedTaskId, current.text)
                }
                val started = TimeSource.Monotonic.markNow()
                val result = withTimeout(TurnTimeoutMillis) {
                    val credentials = modelSettings.credentials()
                    if (credentials == null && (modelConfiguration.value.hasKey || !allowFake)) {
                        throw TurnFailure("无法读取模型配置，请重新保存 API Key")
                    }
                    if (credentials == null) {
                        val text = collectAnswer(current)
                        val proposal = if (current.optimize) withContext(Dispatchers.Default) { context.proposal() } else null
                        PreparedTurn(text, listOfNotNull(proposal))
                    } else {
                        val conversation = store.context(current.sessionId) ?: throw TurnFailure("该对话已删除")
                        val onRequest: ((String) -> Unit)? = if (captureModelRequests) {
                            { body -> capturedModelRequest.value = ModelRequestPreview(current.sessionId, body.previewChunks()) }
                        } else null
                        retryModel(current, started) {
                            withContext(Dispatchers.Default) {
                                tools.respond(
                                    credentials, current, snapshot, context, conversation,
                                    readConversation = { before, limit -> store.earlierMessages(current.sessionId, before, limit) },
                                    onPreview = { preview -> runningState.value = RunningTurn(current.sessionId, preview) },
                                    onRequest = onRequest,
                                )
                            }
                        }
                    }
                }
                if (result.text.isBlank()) throw TurnFailure("模型没有返回完整回复")
                if (current.optimize && context.date != calendar.today()) throw TurnFailure("日期已切换，请重新优化今天")
                currentCoroutineContext().ensureActive()
                store.commit(current, result)
            } catch (_: TimeoutCancellationException) {
                request?.let { store.endTurn(it, RequestState.Failed, "生成超时，可以重试") }
            } catch (failure: CancellationException) {
                withContext(NonCancellable) { request?.let { store.endTurn(it, RequestState.Cancelled, "已取消生成") } }
                throw failure
            } catch (failure: TurnFailure) {
                request?.let { store.endTurn(it, RequestState.Failed, failure.message) }
            } catch (failure: ModelFailure) {
                request?.let { store.endTurn(it, RequestState.Failed, failure.message) }
            } catch (_: InvalidTask) {
                request?.let { store.endTurn(it, RequestState.Failed, "工作区或日期已变化，请重试") }
            } catch (_: SQLiteException) {
                errorState.value = "本机会话保存失败"
                request?.let { runCatching { store.endTurn(it, RequestState.Failed, errorState.value) } }
            } finally {
                if (request == null && clearedDraft != null && draftEdits[sessionId] === clearedDraft) {
                    setDraft(sessionId, previousDraft)
                }
                runningState.value = null
                turn = null
            }
        }
        return true
    }

    private suspend fun retryModel(request: MessageRow, started: TimeMark, call: suspend () -> PreparedTurn): PreparedTurn {
        var retries = 0
        while (true) {
            try {
                return call()
            } catch (failure: ModelFailure) {
                if (!failure.retryable || retries >= 3) throw failure
                val wait = maxOf(250L shl retries, failure.retryAfterMillis ?: 0L)
                if (wait >= TurnTimeoutMillis - started.elapsedNow().inWholeMilliseconds) throw failure
                runningState.value = RunningTurn(request.sessionId, retry = ++retries)
                delay(wait)
            }
        }
    }

    private suspend fun collectAnswer(request: MessageRow): String {
        val response = StringBuilder()
        transport.stream(request.text).collect { delta ->
            response.append(delta)
            runningState.value = RunningTurn(request.sessionId, response.toString())
        }
        return response.toString()
    }

    private fun safely(operation: suspend () -> Unit) {
        scope.launch {
            try {
                operation()
            } catch (_: SQLiteException) {
                errorState.value = "本机会话保存失败"
            }
        }
    }

    private class DraftEdit(val text: String)
}

internal data class Conversation(
    val sessionId: String,
    val messages: List<MessageRow>,
    val cards: List<com.pace.app.data.CardRow>,
)

private class TurnFailure(message: String) : Exception(message)

private fun String.previewChunks(): List<String> = buildList {
    var start = 0
    while (start < length) {
        var end = start + minOf(PreviewChunkLength, length - start)
        if (end < length) {
            var lineEnd = end - 1
            while (lineEnd >= start && this@previewChunks[lineEnd] != '\n') lineEnd--
            if (lineEnd >= start) end = lineEnd + 1
            else if (this@previewChunks[end - 1].isHighSurrogate()) end--
        }
        add(substring(start, end))
        start = end
    }
}
