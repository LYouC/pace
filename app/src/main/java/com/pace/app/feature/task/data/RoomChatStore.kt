package com.pace.app.feature.task.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import com.pace.app.core.model.ModelFailure
import com.pace.app.feature.task.agent.AgentChangeProposal
import com.pace.app.feature.task.agent.AgentConversationContext
import com.pace.app.feature.task.agent.CardStatus
import com.pace.app.feature.task.agent.MessageRole
import com.pace.app.feature.task.agent.PreparedTurn
import com.pace.app.feature.task.agent.ProposalVersion
import com.pace.app.feature.task.agent.RequestState
import com.pace.app.feature.task.domain.InvalidTask
import com.pace.app.feature.task.domain.ProposedTask
import com.pace.app.feature.task.domain.TaskError
import com.pace.app.feature.task.domain.TaskResult
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "chat_sessions")
internal data class SessionRow(
    @PrimaryKey val id: String,
    val title: String,
    val draft: String,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val activityOrder: Long = 0L,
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
    val groupId: String? = null,
    val groupRevision: String? = null,
)

@Entity(
    tableName = "adjustment_groups",
    foreignKeys = [ForeignKey(
        entity = MessageRow::class, parentColumns = ["id"], childColumns = ["messageId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("messageId")],
)
internal data class AdjustmentGroupRow(
    @PrimaryKey val id: String,
    val messageId: String,
    val revision: String,
    val date: String,
    val commands: String,
    val guard: String,
) {
    val version get() = ProposalVersion(id, revision)
}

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

    @Upsert
    suspend fun saveCards(cards: List<CardRow>)

    @Query("DELETE FROM adjustment_cards WHERE id = :id")
    suspend fun deleteCard(id: String)

    @Query("SELECT * FROM adjustment_groups WHERE id = :id")
    suspend fun adjustmentGroup(id: String): AdjustmentGroupRow?

    @Query("SELECT * FROM adjustment_cards WHERE groupId = :groupId")
    suspend fun groupCards(groupId: String): List<CardRow>

    @Upsert
    suspend fun saveGroup(group: AdjustmentGroupRow)

    @Query("UPDATE adjustment_cards SET status = :status, error = :error WHERE id = :id")
    suspend fun setCardStatus(id: String, status: String, error: String? = null)

}

internal class RoomChatStore(
    private val db: PaceDatabase,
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
    suspend fun pendingCards(id: String) = dao.pendingCards(id)

    suspend fun context(id: String, limit: Int = AgentConversationContext.MessageLimit): AgentConversationContext? = db.withTransaction {
        if (dao.session(id) == null) return@withTransaction null
        val history = recentMessages(id, limit + 1)
        val recent = history.takeLast(limit)
        val pending = pendingCards(id)
        AgentConversationContext(
            recent = recent,
            pending = pending,
            hasEarlierMessages = history.size > limit,
            decided = dao.decidedCards(recent.map(MessageRow::id)),
            groups = pending.mapNotNull(CardRow::groupId).distinct().mapNotNull { dao.adjustmentGroup(it) },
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

    suspend fun commit(
        message: MessageRow,
        reply: PreparedTurn,
        applyDirectly: (suspend (AgentChangeProposal) -> TaskResult)? = null,
    ) = db.withTransaction {
        val request = dao.message(message.id) ?: return@withTransaction
        if (request.sessionId != message.sessionId || request.role != MessageRole.User.name ||
            request.state != RequestState.Running.name
        ) return@withTransaction
        val assistantId = "${message.id}-assistant"
        val now = wallTime().toEpochMilli()
        val session = dao.session(message.sessionId) ?: return@withTransaction
        val changes = if (applyDirectly == null) emptyList() else buildList {
            for (proposal in reply.proposals) {
                if (proposal.tasks.isEmpty()) continue
                val result = applyDirectly(proposal)
                if (result is TaskResult.Failed) {
                    if (result.error == TaskError.Storage) throw ModelFailure("工作区写入失败，请重试")
                    throw InvalidTask(result.error)
                }
                addAll(proposal.tasks)
            }
        }
        // Workspace writes and the recorded result roll back together, including across independent groups.
        val text = if (changes.isEmpty()) reply.text else buildString {
            appendLine("已执行以下改动")
            changes.forEach { task ->
                appendLine(task.title)
                appendLine(task.changes)
                appendLine()
            }
            append(reply.text)
        }.trimEnd()
        dao.insertMessage(
            MessageRow(
                assistantId, session.id, MessageRole.Assistant.name, text, now, false, null, RequestState.Completed.name,
                messageOrder = dao.nextMessageOrder(session.id),
            ),
        )
        if (applyDirectly == null) reply.proposals.forEach { saveProposal(session.id, assistantId, it) }
        dao.setRequestState(message.id, RequestState.Completed.name)
        dao.updateActivity(session.id, session.title, now, dao.nextActivityOrder())
    }

    private suspend fun saveProposal(sessionId: String, messageId: String, proposal: AgentChangeProposal) {
        val (id, revision) = proposal.version
        val previous = dao.adjustmentGroup(id)
        val pending = dao.pendingCards(sessionId)
        val previousCards = pending.filter { it.groupId == id }
        if (previous?.version != proposal.replaces ||
            previous != null && (previousCards.isEmpty() || dao.message(previous.messageId)?.sessionId != sessionId)
        ) throw ModelFailure("待确认方案已经变化，请重新核实")
        val taskIds = proposal.tasks.mapTo(hashSetOf(), ProposedTask::id)
        if (pending.any { it.groupId != null && it.groupId != id && it.taskId in taskIds }) {
            throw ModelFailure("任务已有其他待确认方案，请先处理原方案")
        }
        val previousByTask = previousCards.associateBy(CardRow::taskId)
        if (proposal.tasks.isEmpty() && previous == null) return
        dao.saveGroup(AdjustmentGroupRow(id, messageId, revision, proposal.date.toString(), proposal.commands, proposal.guard))
        previousCards.filterNot { it.taskId in taskIds }.forEach { dao.deleteCard(it.id) }
        dao.saveCards(proposal.tasks.map { task ->
            CardRow(
                previousByTask[task.id]?.id ?: "$id/${task.id}", messageId, task.id, task.title,
                proposal.date.toString(), task.changes, proposal.reason, CardStatus.Pending.name,
                groupId = id, groupRevision = revision,
            )
        })
    }

    suspend fun decideGroup(
        version: ProposalVersion,
        accept: Boolean,
        apply: suspend (AdjustmentGroupRow, List<CardRow>) -> TaskResult,
    ) = db.withTransaction {
        val group = dao.adjustmentGroup(version.id) ?: return@withTransaction
        if (group.version != version) return@withTransaction
        val cards = dao.groupCards(group.id)
        if (cards.isEmpty() || cards.any {
                it.status != CardStatus.Pending.name || it.groupRevision != version.revision
            }) return@withTransaction
        if (accept) {
            val result = apply(group, cards)
            if (result is TaskResult.Failed) {
                cards.forEach { dao.setCardStatus(it.id, CardStatus.Pending.name, result.error.name) }
                return@withTransaction
            }
        }
        val status = if (accept) CardStatus.Accepted else CardStatus.Rejected
        cards.forEach { dao.setCardStatus(it.id, status.name) }
    }

}
