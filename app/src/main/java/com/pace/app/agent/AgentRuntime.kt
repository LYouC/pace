package com.pace.app.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.agent.exception.AIAgentMaxNumberOfIterationsReachedException
import ai.koog.prompt.Prompt
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import com.pace.app.data.MessageRow
import com.pace.app.data.ModelCredentials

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
        onPreview: (String) -> Unit,
        onRequest: ((String) -> Unit)? = null,
        onRetry: (Int) -> Unit = {},
    ): PreparedTurn {
        val prompt = Prompt.builder(request.id).system(systemPrompt(context, conversation))
        conversation.recent.filterNot { it.id == request.id }.forEach { message ->
            if (message.role == MessageRole.User.name) prompt.user(message.text) else prompt.assistant(message.text)
        }
        val model = LLModel(
            LLMProvider.OpenAI, credentials.settings.model,
            listOf(LLMCapability.Completion, LLMCapability.Tools, LLMCapability.OpenAIEndpoint.Completions),
        )
        val tools = WorkspaceAgentTools(request.id, context, conversation, readConversation)
        return transport.executor(credentials, onPreview, onRequest, onRetry).use { executor ->
            val agent = AIAgent(
                promptExecutor = executor,
                // Start, up to 24 requests and 23 tool batches, then finish.
                agentConfig = AIAgentConfig(prompt.build(), model, maxAgentIterations = 49),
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
