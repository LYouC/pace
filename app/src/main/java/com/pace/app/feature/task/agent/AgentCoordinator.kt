package com.pace.app.feature.task.agent

import android.database.sqlite.SQLiteException
import com.pace.app.core.model.ModelFailure
import com.pace.app.core.model.ModelSettingsStore
import com.pace.app.core.model.ReplyActivity
import com.pace.app.core.model.ReplyPreview
import com.pace.app.core.time.DeviceCalendar
import com.pace.app.feature.task.data.CardRow
import com.pace.app.feature.task.data.MessageRow
import com.pace.app.feature.task.data.RoomChatStore
import com.pace.app.feature.task.data.SessionRow
import com.pace.app.feature.task.data.WorkbenchPreferences
import com.pace.app.feature.task.domain.InvalidTask
import com.pace.app.feature.task.domain.Workspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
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

private const val TurnTimeoutMillis = 120_000L
private const val PreviewChunkLength = 1_200

internal class AgentCoordinator(
    private val store: RoomChatStore,
    private val workspace: Workspace,
    private val calendar: DeviceCalendar,
    private val workbench: WorkbenchPreferences,
    private val fakeModel: FakeModelTransport,
    private val modelSettings: ModelSettingsStore,
    val allowFake: Boolean,
    private val scope: CoroutineScope,
    private val tools: AgentRuntime = AgentRuntime(),
    private val captureModelRequests: Boolean = false,
    private val notificationsAllowed: () -> Boolean = { true },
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

    fun decideGroup(version: ProposalVersion, accept: Boolean) = safely { store.decideGroup(version, accept, workspace::confirmAgentProposal) }

    fun cancel() {
        turn?.cancel()
    }

    private suspend fun context(focusedId: String?, query: String = ""): AgentContext {
        val now = calendar.now()
        return AgentContext(workspace.read(now.toLocalDate()), now, focusedId, workbench.energy.value, workbench.preference.value, query, notificationsAllowed())
    }

    suspend fun previewContext(sessionId: String, input: String): List<String>? {
        if (active.value != sessionId) return null
        val focus = focusedTaskId
        val draft = input.trim()
        return try {
            val preview = withContext(Dispatchers.Default) {
                val conversation = store.context(sessionId, AgentConversationContext.MessageLimit - 1)
                    ?: return@withContext null
                buildString {
                    append(context(focus, draft).text())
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
            { withContext(Dispatchers.Default) { context(focus).hasTodayWork } }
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
        val executionMode = workbench.agentExecutionMode.value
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
                runningState.update { it?.copy(requestId = current.id) }
                val context = withContext(Dispatchers.Default) { context(current.focusedTaskId, current.text) }
                val result = withTimeout(TurnTimeoutMillis) {
                    val credentials = modelSettings.credentials()
                    if (credentials == null && (modelConfiguration.value.hasKey || !allowFake)) {
                        throw TurnFailure("无法读取模型配置，请重新保存 API Key")
                    }
                    if (credentials == null) {
                        val proposal = if (current.optimize) context.demoProposal()?.let { (actions, reason) ->
                            AgentChangeProposal.preview(
                                context.workspace, actions,
                                ProposalVersion("${current.id}/demo", current.id), null, reason,
                            )
                        } else null
                        val text = collectAnswer(showText = proposal == null || executionMode == AgentExecutionMode.ConfirmEachTime)
                        PreparedTurn(text, proposals = listOfNotNull(proposal))
                    } else {
                        val conversation = store.context(current.sessionId) ?: throw TurnFailure("该对话已删除")
                        val onRequest: ((String) -> Unit)? = if (captureModelRequests) {
                            { body -> capturedModelRequest.value = ModelRequestPreview(current.sessionId, body.previewChunks()) }
                        } else null
                        withContext(Dispatchers.Default) {
                            tools.respond(
                                credentials, current, context, conversation,
                                readConversation = { before, limit -> store.earlierMessages(current.sessionId, before, limit) },
                                onPreview = ::showReply,
                                onRequest = onRequest,
                                executionMode = executionMode,
                            )
                        }
                    }
                }
                if (result.text.isBlank()) throw TurnFailure("模型没有返回完整回复")
                if (current.optimize && context.date != calendar.today()) throw TurnFailure("日期已切换，请重新优化今天")
                currentCoroutineContext().ensureActive()
                store.commit(
                    current, result,
                    applyDirectly = if (executionMode == AgentExecutionMode.Direct) workspace::applyAgentProposal else null,
                )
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

    private fun showReply(reply: ReplyPreview) {
        runningState.update { it?.copy(reply = reply) }
    }

    private suspend fun collectAnswer(showText: Boolean): String {
        val response = StringBuilder()
        fakeModel.stream().collect { delta ->
            response.append(delta)
            showReply(ReplyPreview(if (showText) ReplyActivity.Writing(response.toString()) else ReplyActivity.Processing))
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
    val cards: List<CardRow>,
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
