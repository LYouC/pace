package com.pace.app.agent

import com.pace.app.data.CardRow
import com.pace.app.data.MessageRow
import java.time.LocalDate

internal enum class MessageRole { User, Assistant }
internal enum class RequestState { Running, Completed, Failed, Cancelled }
internal enum class CardStatus(val label: String) {
    Pending("待确认"),
    Accepted("已接受"),
    Rejected("已拒绝"),
    Failed("执行失败"),
}

internal fun CardRow.contextResult(): String = "$taskTitle · ${CardStatus.valueOf(status).label}\n$scope"

internal data class TaskDraft(
    val title: String,
    val description: String = "",
    val startDate: String? = null,
    val expectedDate: String? = null,
)

internal data class SessionMemory(val summary: String = "", val taskDraft: TaskDraft? = null)
internal data class TaskDraftUpdate(val draft: TaskDraft?)

internal data class AgentConversationContext(
    val recent: List<MessageRow> = emptyList(),
    val memory: SessionMemory = SessionMemory(),
    val pending: List<CardRow> = emptyList(),
    val hasEarlierMessages: Boolean = false,
    val decided: List<CardRow> = emptyList(),
) {
    companion object {
        const val MessageLimit = 12
    }
}

internal data class Adjustment(
    val taskId: String,
    val taskTitle: String,
    val date: LocalDate,
    val scope: String,
    val reason: String,
    val commands: String,
    val guard: String,
)

internal data class RunningTurn(val sessionId: String, val preview: String = "", val retry: Int = 0)

internal data class ModelRequestPreview(val sessionId: String, val chunks: List<String>)
