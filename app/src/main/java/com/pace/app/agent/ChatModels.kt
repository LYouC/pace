package com.pace.app.agent

import com.pace.app.data.CardRow
import com.pace.app.data.AdjustmentGroupRow
import com.pace.app.data.MessageRow
import java.util.UUID

internal enum class MessageRole { User, Assistant }
internal enum class RequestState { Running, Completed, Failed, Cancelled }
internal enum class AgentExecutionMode(val label: String) {
    ConfirmEachTime("每次确认"),
    Direct("直接执行"),
}
internal enum class CardStatus(val label: String) {
    Pending("待确认"),
    Accepted("已接受"),
    Rejected("已拒绝"),
    Failed("执行失败"),
}

internal fun CardRow.contextResult(): String = "$taskTitle · ${CardStatus.valueOf(status).label}\n$scope"

internal data class AgentConversationContext(
    val recent: List<MessageRow> = emptyList(),
    val pending: List<CardRow> = emptyList(),
    val hasEarlierMessages: Boolean = false,
    val decided: List<CardRow> = emptyList(),
    val groups: List<AdjustmentGroupRow> = emptyList(),
) {
    companion object {
        const val MessageLimit = 12
    }
}

internal sealed interface ReplyActivity {
    data object Waiting : ReplyActivity
    data object Thinking : ReplyActivity
    data object UsingTools : ReplyActivity
    data object PreparingChanges : ReplyActivity
    data class Retrying(val attempt: Int) : ReplyActivity
    data class Writing(val text: String) : ReplyActivity
}

internal data class ReplyPreview(val activity: ReplyActivity = ReplyActivity.Waiting, val reasoning: String = "")

internal data class RunningTurn(
    val sessionId: String,
    val id: String = UUID.randomUUID().toString(),
    val requestId: String? = null,
    val reply: ReplyPreview = ReplyPreview(),
)

internal data class ModelRequestPreview(val sessionId: String, val chunks: List<String>)
