package com.pace.app.data

import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction
import com.pace.app.agent.AgentCommands
import com.pace.app.agent.AgentConversationContext
import com.pace.app.agent.CardDecision
import com.pace.app.agent.CardStatus
import com.pace.app.agent.MessageRole
import com.pace.app.agent.ModelFailure
import com.pace.app.agent.PreparedTurn
import com.pace.app.agent.RequestState
import com.pace.app.agent.SessionMemory
import com.pace.app.agent.TaskDraft
import com.pace.app.domain.InvalidTask
import com.pace.app.domain.TaskError
import com.pace.app.domain.TaskResult
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray

@Entity(tableName = "chat_sessions")
internal data class SessionRow(
    @PrimaryKey val id: String,
    val title: String,
    val draft: String,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val memory: String = "",
    @ColumnInfo(defaultValue = "0") val activityOrder: Long = 0L,
    @Embedded(prefix = "task_draft_") val taskDraft: TaskDraft? = null,
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [ForeignKey(
        entity = SessionRow::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("sessionId", "messageOrder")],
)
internal data class MessageRow(
    @PrimaryKey val id: String,
    val sessionId: String,
    val role: String,
    val text: String,
    val createdAt: Long,
    val optimize: Boolean,
    val focusedTaskId: String?,
    val state: String,
    val error: String? = null,
    @ColumnInfo(defaultValue = "0") val messageOrder: Long = 0L,
)

@Entity(
    tableName = "adjustment_cards",
    foreignKeys = [ForeignKey(
        entity = MessageRow::class, parentColumns = ["id"], childColumns = ["messageId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("messageId")],
)
internal data class CardRow(
    @PrimaryKey val id: String,
    val messageId: String,
    val taskId: String,
    val taskTitle: String,
    val date: String,
    val scope: String,
    val reason: String,
    val status: String,
    val error: String? = null,
    val commands: String,
    val guard: String,
)

@Dao
internal interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY activityOrder DESC")
    fun observeSessions(): Flow<List<SessionRow>>

    @Query("SELECT * FROM chat_sessions ORDER BY activityOrder DESC LIMIT 1")
    suspend fun latestSession(): SessionRow?

    @Query("SELECT * FROM chat_sessions WHERE id = :id")
    suspend fun session(id: String): SessionRow?

    @Insert
    suspend fun insertSession(session: SessionRow)

    @Query("UPDATE chat_sessions SET draft = :text WHERE id = :id")
    suspend fun saveDraft(id: String, text: String)

    @Query("SELECT COALESCE(MAX(activityOrder), 0) + 1 FROM chat_sessions")
    suspend fun nextActivityOrder(): Long

    @Query("UPDATE chat_sessions SET title = :title, updatedAt = :timestamp, activityOrder = :order WHERE id = :id")
    suspend fun updateActivity(id: String, title: String, timestamp: Long, order: Long)

    @Query("""
        UPDATE chat_sessions SET memory = :summary, task_draft_title = :title, task_draft_description = :description,
            task_draft_startDate = :startDate, task_draft_expectedDate = :expectedDate WHERE id = :id
    """)
    suspend fun saveMemory(id: String, summary: String, title: String?, description: String?, startDate: String?, expectedDate: String?)

    @Query("DELETE FROM chat_sessions WHERE id = :id")
    suspend fun deleteSession(id: String)

    @Query("""
        DELETE FROM chat_sessions WHERE id IN (
            SELECT id FROM chat_sessions AS session WHERE id != :current
            ORDER BY (session.id = :retained OR EXISTS (
                SELECT 1 FROM chat_messages WHERE sessionId = session.id AND state = 'Running'
            )) DESC, activityOrder DESC LIMIT -1 OFFSET 999
        )
    """)
    suspend fun trimSessions(current: String, retained: String)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :id ORDER BY messageOrder")
    fun observeMessages(id: String): Flow<List<MessageRow>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :id ORDER BY messageOrder DESC LIMIT :count")
    suspend fun recentMessages(id: String, count: Int): List<MessageRow>

    @Query("""
        SELECT * FROM chat_messages WHERE sessionId = :id AND messageOrder < (
            SELECT messageOrder FROM chat_messages WHERE id = :before AND sessionId = :id
        ) ORDER BY messageOrder DESC LIMIT :count
    """)
    suspend fun earlierMessages(id: String, before: String, count: Int): List<MessageRow>

    @Query("SELECT COALESCE(MAX(messageOrder), 0) + 1 FROM chat_messages WHERE sessionId = :id")
    suspend fun nextMessageOrder(id: String): Long

    @Insert
    suspend fun insertMessage(message: MessageRow)

    @Query("SELECT * FROM chat_messages WHERE id = :id")
    suspend fun message(id: String): MessageRow?

    @Query("UPDATE chat_messages SET state = :state, error = :error WHERE id = :id")
    suspend fun setRequestState(id: String, state: String, error: String? = null)

    @Query("UPDATE chat_messages SET state = :state, error = :error WHERE id = :id AND state = 'Running'")
    suspend fun finishRunningRequest(id: String, state: String, error: String?)

    @Query("UPDATE chat_messages SET state = 'Failed', error = '上次生成已中断，可以重试' WHERE state = 'Running'")
    suspend fun recoverInterruptedRequests()

    @Query("SELECT cards.* FROM adjustment_cards AS cards JOIN chat_messages AS message ON cards.messageId = message.id WHERE message.sessionId = :sessionId ORDER BY cards.rowid")
    fun observeCards(sessionId: String): Flow<List<CardRow>>

    @Query("SELECT cards.* FROM adjustment_cards AS cards JOIN chat_messages AS message ON cards.messageId = message.id WHERE message.sessionId = :sessionId AND cards.status = 'Pending' ORDER BY cards.rowid")
    suspend fun pendingCards(sessionId: String): List<CardRow>

    @Query("""
        SELECT * FROM adjustment_cards
        WHERE messageId IN (:messageIds) AND status IN ('Accepted', 'Rejected', 'Failed')
        ORDER BY rowid
    """)
    suspend fun decidedCards(messageIds: List<String>): List<CardRow>

    @Query("SELECT * FROM adjustment_cards WHERE id = :id")
    suspend fun card(id: String): CardRow?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCards(cards: List<CardRow>)

    @Query("UPDATE adjustment_cards SET status = :status, error = :error WHERE id = :id")
    suspend fun setCardStatus(id: String, status: String, error: String? = null)

    @Query("UPDATE adjustment_cards SET commands = :commands, guard = :guard, scope = :scope WHERE id = :id")
    suspend fun updateCard(id: String, commands: String, guard: String, scope: String)
}

internal class RoomChatStore(
    private val db: PaceDatabase,
    private val workspace: RoomWorkspace,
    private val wallTime: () -> Instant = Instant::now,
) {
    private val dao = db.chatDao()
    val sessions = dao.observeSessions()

    fun messages(id: String) = dao.observeMessages(id)
    fun cards(id: String) = dao.observeCards(id)
    suspend fun saveDraft(id: String, text: String) = dao.saveDraft(id, text)
    suspend fun recoverInterruptedRequests() = dao.recoverInterruptedRequests()
    suspend fun recentMessages(id: String, count: Int = 12) = dao.recentMessages(id, count).asReversed()
    suspend fun earlierMessages(id: String, before: String, count: Int) =
        dao.earlierMessages(id, before, count).asReversed()
    suspend fun memory(id: String) = dao.session(id)?.let { SessionMemory(it.memory, it.taskDraft) } ?: SessionMemory()
    suspend fun pendingCards(id: String) = dao.pendingCards(id)

    suspend fun context(id: String, limit: Int = AgentConversationContext.MessageLimit): AgentConversationContext? = db.withTransaction {
        val session = dao.session(id) ?: return@withTransaction null
        val history = recentMessages(id, limit + 1)
        val recent = history.takeLast(limit)
        AgentConversationContext(
            recent = recent,
            memory = SessionMemory(session.memory, session.taskDraft),
            pending = pendingCards(id),
            hasEarlierMessages = history.size > limit,
            decided = dao.decidedCards(recent.map(MessageRow::id)),
        )
    }

    suspend fun initialSession(preferredId: String?): SessionRow = db.withTransaction {
        preferredId?.let { dao.session(it) } ?: dao.latestSession() ?: newSessionInTransaction()
    }

    suspend fun newSession(retainedSessionId: String? = null) = db.withTransaction { newSessionInTransaction(retainedSessionId) }

    suspend fun deleteSession(id: String): SessionRow = db.withTransaction {
        dao.deleteSession(id)
        dao.latestSession() ?: newSessionInTransaction()
    }

    private suspend fun newSessionInTransaction(retainedSessionId: String? = null): SessionRow {
        val row = SessionRow(
            UUID.randomUUID().toString(), "新对话", "", wallTime().toEpochMilli(), activityOrder = dao.nextActivityOrder(),
        )
        dao.insertSession(row)
        dao.trimSessions(row.id, retainedSessionId ?: row.id)
        return row
    }

    suspend fun beginTurn(sessionId: String, text: String, optimize: Boolean, focusedTask: String?): MessageRow? =
        db.withTransaction {
            val session = dao.session(sessionId) ?: return@withTransaction null
            val now = wallTime().toEpochMilli()
            val message = MessageRow(
                UUID.randomUUID().toString(), sessionId, MessageRole.User.name, text, now, optimize,
                focusedTask, RequestState.Running.name,
                messageOrder = dao.nextMessageOrder(sessionId),
            )
            dao.insertMessage(message)
            if (!optimize) dao.saveDraft(sessionId, "")
            val title = if (session.title == "新对话") text.take(40) else session.title
            dao.updateActivity(sessionId, title, now, dao.nextActivityOrder())
            message
        }

    suspend fun retry(message: MessageRow): MessageRow? = db.withTransaction {
        val latest = dao.recentMessages(message.sessionId, 1).singleOrNull()
        if (latest?.id != message.id || latest.state !in setOf(RequestState.Failed.name, RequestState.Cancelled.name)) {
            return@withTransaction null
        }
        val session = dao.session(message.sessionId) ?: return@withTransaction null
        dao.setRequestState(message.id, RequestState.Running.name)
        dao.updateActivity(session.id, session.title, wallTime().toEpochMilli(), dao.nextActivityOrder())
        latest.copy(state = RequestState.Running.name, error = null)
    }

    suspend fun endTurn(message: MessageRow, state: RequestState, error: String? = null) =
        dao.finishRunningRequest(message.id, state.name, error)

    private suspend fun recordStaleCardAcceptance(sessionId: String, decision: CardDecision) {
        val card = dao.card(decision.card.id) ?: return
        if (card != decision.card || card.status != CardStatus.Pending.name ||
            dao.message(card.messageId)?.sessionId != sessionId
        ) return
        val conflict = workspace.cardAcceptanceConflict(decision) ?: return
        dao.setCardStatus(card.id, CardStatus.Failed.name, conflict.name)
    }

    suspend fun commit(message: MessageRow, reply: PreparedTurn) {
        try {
            db.withTransaction { commitRunningTurn(message, reply) }
        } catch (failure: CardCommitFailure) {
            db.withTransaction {
                if (dao.card(failure.card.id) == failure.card) {
                    dao.setCardStatus(failure.card.id, CardStatus.Failed.name, failure.error.name)
                }
            }
            throw InvalidTask(failure.error)
        }
    }

    private suspend fun commitRunningTurn(message: MessageRow, reply: PreparedTurn) {
        val request = dao.message(message.id) ?: return
        if (request.sessionId != message.sessionId || request.role != MessageRole.User.name ||
            request.state != RequestState.Running.name
        ) return
        val assistantId = "${message.id}-assistant"
        val now = wallTime().toEpochMilli()
        val session = dao.session(message.sessionId) ?: return
        reply.staleCardAcceptances.forEach { recordStaleCardAcceptance(session.id, it) }
        if (reply.direct.isNotEmpty()) {
            workspace.applyCommands(
                reply.direct, requireNotNull(reply.date), requireNotNull(reply.directGuard), verifyDate = true, seed = message.id,
            )
        }
        reply.decisions.forEach { decision ->
            val card = decision.card
            if (card.status != CardStatus.Pending.name || dao.card(card.id) != card ||
                dao.message(card.messageId)?.sessionId != session.id
            ) throw ModelFailure("待确认方案已处理或发生变化，请重新核实")
            val result = applyCardDecision(card, decision.accept, decision.stepsOnly)
            if (result is TaskResult.Failed) throw CardCommitFailure(card, result.error)
        }
        dao.insertMessage(
            MessageRow(
                assistantId, session.id, MessageRole.Assistant.name, reply.text, now, false, null, RequestState.Completed.name,
                messageOrder = dao.nextMessageOrder(session.id),
            ),
        )
        dao.insertCards(reply.adjustments.mapIndexed { i, event ->
            CardRow(
                "$assistantId-$i", assistantId, event.taskId, event.taskTitle, event.date.toString(),
                event.scope, event.reason, CardStatus.Pending.name, commands = event.commands, guard = event.guard,
            )
        })
        dao.setRequestState(message.id, RequestState.Completed.name)
        dao.updateActivity(session.id, session.title, now, dao.nextActivityOrder())
        if (reply.memory != null || reply.taskDraftUpdate != null) {
            val draft = if (reply.taskDraftUpdate == null) session.taskDraft else reply.taskDraftUpdate.draft
            dao.saveMemory(session.id, reply.memory ?: session.memory, draft?.title, draft?.description, draft?.startDate, draft?.expectedDate)
        }
    }

    suspend fun decideCard(id: String, accept: Boolean) = db.withTransaction {
        val card = dao.card(id) ?: return@withTransaction
        if (card.status != CardStatus.Pending.name) return@withTransaction
        val result = applyCardDecision(card, accept)
        if (result is TaskResult.Failed) dao.setCardStatus(id, CardStatus.Failed.name, result.error.name)
    }

    private suspend fun applyCardDecision(card: CardRow, accept: Boolean, stepsOnly: Boolean = false): TaskResult {
        if (!accept) {
            dao.setCardStatus(card.id, CardStatus.Rejected.name)
            return TaskResult.Saved
        }
        val result = try {
            val actions = AgentCommands.decodeActions(card.commands)
            val date = LocalDate.parse(card.date)
            if (stepsOnly) {
                val remaining = workspace.applyStepsOnly(actions, date, card.guard, card.id)
                if (remaining.commands.isNotEmpty()) {
                    dao.updateCard(card.id, JsonArray(remaining.commands).toString(), remaining.guard, remaining.summary)
                    return TaskResult.Saved
                }
            } else {
                workspace.applyCommands(actions, date, card.guard, verifyDate = false, seed = card.id)
            }
            TaskResult.Saved
        } catch (failure: InvalidTask) {
            TaskResult.Failed(failure.error)
        } catch (_: IllegalArgumentException) {
            TaskResult.Failed(TaskError.ArrangementUnavailable)
        } catch (_: ModelFailure) {
            TaskResult.Failed(TaskError.ArrangementUnavailable)
        }
        if (result == TaskResult.Saved) dao.setCardStatus(card.id, CardStatus.Accepted.name)
        return result
    }
}

private class CardCommitFailure(val card: CardRow, val error: TaskError) : Exception()
