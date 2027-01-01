package com.pace.app.feature.task.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.agent.exception.AIAgentMaxNumberOfIterationsReachedException
import ai.koog.prompt.dsl.prompt
import com.pace.app.core.model.KoogModelTransport
import com.pace.app.core.model.ModelCredentials
import com.pace.app.core.model.ModelFailure
import com.pace.app.core.model.ReplyActivity
import com.pace.app.core.model.ReplyPreview
import com.pace.app.core.model.requestModel
import com.pace.app.core.model.requestParams
import com.pace.app.feature.task.data.MessageRow

internal data class PreparedTurn(
    val text: String,
    val proposals: List<AgentChangeProposal> = emptyList(),
)

internal class AgentRuntime(private val transport: KoogModelTransport = KoogModelTransport()) {
    suspend fun respond(
        credentials: ModelCredentials,
        request: MessageRow,
        context: AgentContext,
        conversation: AgentConversationContext,
        readConversation: suspend (String, Int) -> List<MessageRow>,
        onPreview: (ReplyPreview) -> Unit = {},
        onRequest: ((String) -> Unit)? = null,
        executionMode: AgentExecutionMode = AgentExecutionMode.ConfirmEachTime,
    ): PreparedTurn {
        val prompt = prompt(request.id, credentials.requestParams()) {
            system(systemPrompt(context, conversation, executionMode))
            conversation.recent.filterNot { it.id == request.id }.forEach { message ->
                if (message.role == MessageRole.User.name) user(message.text) else assistant(message.text)
            }
        }
        val tools = WorkspaceAgentTools(request.id, context, conversation, readConversation, executionMode)
        return transport.executor(credentials, { preview ->
            onPreview(if (executionMode == AgentExecutionMode.Direct && tools.hasChanges &&
                preview.activity is ReplyActivity.Writing
            ) preview.copy(activity = ReplyActivity.Processing) else preview)
        }, onRequest).use { executor ->
            val agent = AIAgent(
                promptExecutor = executor,
                // Start, up to 24 requests and 23 tool batches, then finish.
                agentConfig = AIAgentConfig(prompt, credentials.requestModel(), maxAgentIterations = 49),
                toolRegistry = tools.registry(),
            )
            try {
                val text = agent.run(request.text).trim()
                PreparedTurn(text, tools.proposals)
            } catch (_: AIAgentMaxNumberOfIterationsReachedException) {
                throw ModelFailure("模型未能在本轮调用上限内完成回复")
            } finally {
                agent.close()
            }
        }
    }
}
