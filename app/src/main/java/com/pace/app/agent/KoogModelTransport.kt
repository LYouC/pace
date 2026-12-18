package com.pace.app.agent

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.http.client.KoogHttpClient
import ai.koog.http.client.KoogHttpClientException
import ai.koog.http.client.ktor.KtorKoogHttpClient
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.clients.ConnectionTimeoutConfig
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.base.AbstractOpenAILLMClient
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIStreamChoice
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIStreamDelta
import ai.koog.prompt.executor.clients.openai.models.OpenAIChatCompletionStreamResponse
import ai.koog.prompt.executor.clients.retry.RetryConfig
import ai.koog.prompt.executor.clients.retry.RetryablePattern
import ai.koog.prompt.executor.clients.retry.toRetryingClient
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.streaming.IncompleteStreamException
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.streaming.toMessageResponse
import com.pace.app.data.ModelCredentials
import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.KLoggerFactory
import io.github.oshai.kotlinlogging.KLoggingEventBuilder
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import io.github.oshai.kotlinlogging.Marker
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.Buffer

internal class ModelFailure(
    message: String,
    val retryable: Boolean = false,
    val retryAfterMillis: Long? = null,
) : IOException(message)

internal data class ModelTestResult(
    val elapsedSeconds: Double,
    val totalTokens: Long?,
    val outputTokens: Int?,
    val reasoningTokens: Int?,
    val hasReasoningContent: Boolean,
)

internal fun ModelCredentials.requestParams() = LLMParams(
    additionalProperties = settings.reasoningEffort?.let { mapOf("reasoning_effort" to JsonPrimitive(it)) },
)

internal fun ModelCredentials.requestModel() = LLModel(
    LLMProvider.OpenAI, settings.model,
    listOf(LLMCapability.Completion, LLMCapability.Tools, LLMCapability.OpenAIEndpoint.Completions),
)

internal class KoogModelTransport(
    private val backend: OkHttpClient = OkHttpClient(),
) {
    init {
        configureKoogLogging
    }

    suspend fun test(credentials: ModelCredentials): ModelTestResult = withTimeout(60_000) {
        val prompt = prompt("model-test", credentials.requestParams()) {
            user("请用约 80 字解释雨是怎么形成的，直接给出正文。")
        }
        var reasoningTokens: Int? = null
        var hasReasoningContent = false
        executor(
            credentials, onPreview = { if (it.reasoning.isNotBlank()) hasReasoningContent = true }, onRequest = null,
            retryRequests = false, onReasoningTokens = { reasoningTokens = it },
        ).use { executor ->
            val start = TimeSource.Monotonic.markNow()
            val response = executor.execute(prompt, credentials.requestModel(), tools = emptyList())
            val elapsed = start.elapsedNow().inWholeNanoseconds.coerceAtLeast(1) / 1_000_000_000.0
            val usage = response.metaInfo
            val total = usage.totalTokensCount?.toLong() ?: usage.inputTokensCount?.let { input ->
                usage.outputTokensCount?.let { output -> input.toLong() + output }
            }
            ModelTestResult(elapsed, total, usage.outputTokensCount, reasoningTokens, hasReasoningContent)
        }
    }

    fun executor(
        credentials: ModelCredentials,
        onPreview: (ReplyPreview) -> Unit,
        onRequest: ((String) -> Unit)?,
        retryRequests: Boolean = true,
        onReasoningTokens: ((Int) -> Unit)? = null,
    ): MultiLLMPromptExecutor {
        val address = credentials.settings.address.toHttpUrl()
        val target = if (address.encodedPath.trimEnd('/').endsWith("/chat/completions")) address
            else (address.toString().trimEnd('/') + "/chat/completions").toHttpUrl()
        var retryAfter: String? = null
        val client = backend.newBuilder()
            .dispatcher(Dispatcher())
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .addInterceptor { chain ->
                val request = chain.request()
                if (onRequest != null) {
                    val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
                    val escapedKey = Json.encodeToString(credentials.key).removeSurrounding("\"")
                    onRequest(body.replace(escapedKey, "[已隐藏]").replace(credentials.key, "[已隐藏]"))
                }
                chain.proceed(request).also { retryAfter = it.header("Retry-After") }
            }
            .build()
        val ktor = HttpClient(OkHttp) {
            followRedirects = false
            engine { preconfigured = client }
        }
        val settings = OpenAIClientSettings(
            baseUrl = target.newBuilder().encodedPath("/").query(null).fragment(null).build().toString(),
            chatCompletionsPath = target.toString(),
            timeoutConfig = ConnectionTimeoutConfig(115_000, 15_000, 50_000),
        )
        val httpClient = AbstractOpenAILLMClient.createConfiguredHttpClient(
            apiKey = credentials.key,
            settings = settings,
            httpClientFactory = KtorKoogHttpClient.Factory(ktor, logger = privateModelLogger),
            clientName = "pace",
        )
        var lastFailure: ModelFailure? = null
        var retryCount = 0
        // Koog decodes SSE chunks upstream of its stream frame collector.
        val previewLock = Any()
        var completedReasoning = ""
        var preview = ReplyPreview()
        fun publish(update: (ReplyPreview) -> ReplyPreview?) = synchronized(previewLock) {
            update(preview)?.let {
                preview = it
                onPreview(it)
            }
        }
        val streamingClient = object : PaceOpenAiClient(settings, httpClient, onReasoningTokens, { delta ->
            publish { current ->
                val separator = if (current.reasoning.isNotEmpty() && current.reasoning.length == completedReasoning.length) "\n\n" else ""
                val reasoning = current.reasoning + separator + delta
                val activity = when (current.activity) {
                    is ReplyActivity.Writing, ReplyActivity.UsingTools -> current.activity
                    else -> if (reasoning.isNotBlank()) ReplyActivity.Thinking else current.activity
                }
                ReplyPreview(activity, reasoning)
            }
        }) {
            override fun close() {
                super.close()
                ktor.close()
            }

            override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>) = try {
                retryAfter = null
                publish { if (it.activity is ReplyActivity.Retrying) null else it.copy(activity = ReplyActivity.Waiting) }
                readResponse(this, prompt, model, tools) { activity ->
                    publish { it.copy(activity = activity) }
                }.also {
                    synchronized(previewLock) { completedReasoning = preview.reasoning }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val classified = failure as? ModelFailure ?: safeFailure(failure, retryAfter)
                lastFailure = classified
                throw classified
            }
        }
        if (!retryRequests) return MultiLLMPromptExecutor(streamingClient)
        val retryingClient = streamingClient.toRetryingClient(
            RetryConfig(
                maxAttempts = 4,
                initialDelay = 250.milliseconds,
                retryablePatterns = listOf(RetryablePattern.Custom {
                    retryCount < 3 && lastFailure?.retryable == true
                }),
                retryAfterExtractor = {
                    publish { ReplyPreview(ReplyActivity.Retrying(++retryCount), completedReasoning) }
                    lastFailure?.retryAfterMillis?.milliseconds
                },
            ),
        )
        return MultiLLMPromptExecutor(retryingClient)
    }

    // Koog's single-run strategy requests complete messages. Forward text as it arrives and
    // supply the assembled response only after the stream has finished successfully.
    private suspend fun readResponse(
        client: OpenAILLMClient,
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
        onActivity: (ReplyActivity) -> Unit,
    ): Message.Assistant {
        val frames = mutableListOf<StreamFrame>()
        val preview = StringBuilder()
        var hasToolCall = false
        client.executeStreaming(prompt, model, tools).collect { frame ->
            when (frame) {
                is StreamFrame.TextDelta -> if (!hasToolCall) {
                    preview.append(frame.text)
                    if (preview.isNotBlank()) onActivity(ReplyActivity.Writing(preview.toString()))
                }
                is StreamFrame.ToolCallDelta -> if (!hasToolCall) {
                    hasToolCall = true
                    onActivity(ReplyActivity.UsingTools)
                }
                is StreamFrame.ToolCallComplete -> {
                    if (frame.id.isNullOrBlank()) throw ModelFailure("工具调用缺少标识")
                    frames.add(frame)
                }
                is StreamFrame.TextComplete, is StreamFrame.ReasoningComplete, is StreamFrame.End -> frames.add(frame)
                else -> Unit
            }
        }
        when (val finish = (frames.lastOrNull() as? StreamFrame.End)?.finishReason) {
            "stop", "tool_calls" -> if (!hasToolCall && (finish != "stop" || preview.isBlank())) {
                throw ModelFailure("模型没有返回完整回复")
            }
            null -> throw ModelFailure("模型回复中断，可以重试", retryable = true)
            "length", "content_filter" -> throw ModelFailure("模型回复未完整生成")
            else -> throw ModelFailure("模型返回了不支持的结束状态")
        }
        val response = frames.toMessageResponse()
        return if (hasToolCall) response.copy(parts = response.parts.filterNot { it is MessagePart.Text }) else response
    }

    private fun safeFailure(error: Exception, retryAfter: String?): ModelFailure {
        val causes = generateSequence<Throwable>(error, Throwable::cause).toList()
        val http = causes.filterIsInstance<KoogHttpClientException>().firstOrNull()
        val status = http?.statusCode
        val wait = retryAfter?.toLongOrNull()?.coerceIn(0L, 120L)?.times(1000L)
            ?: retryAfter?.let {
                runCatching {
                    (ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() -
                        System.currentTimeMillis()).coerceAtLeast(0)
                }.getOrNull()
            }
        return when {
            status in setOf(403, 429) && http?.errorBody.orEmpty().contains("insufficient_quota", ignoreCase = true) ->
                ModelFailure("模型服务额度不足（HTTP $status）")
            status == 401 || status == 403 -> ModelFailure("模型服务鉴权失败，请检查配置")
            status == 429 || status == 408 || status == 425 || status in 500..599 ->
                ModelFailure("模型服务暂时不可用（HTTP $status）", retryable = true, retryAfterMillis = wait)
            status != null -> ModelFailure("模型服务请求失败（HTTP $status）")
            causes.any { it is SSLException } -> ModelFailure("无法验证模型服务的 HTTPS 连接")
            causes.any { it is IOException || it is IncompleteStreamException } ->
                ModelFailure("模型连接中断，可以重试", retryable = true)
            else -> ModelFailure("模型返回了无法读取的回复")
        }
    }
}

private open class PaceOpenAiClient(
    settings: OpenAIClientSettings,
    httpClient: KoogHttpClient,
    private val onReasoningTokens: ((Int) -> Unit)?,
    private val onReasoningDelta: (String) -> Unit,
) : OpenAILLMClient(
    settings = settings,
    httpClient = httpClient,
) {
    override fun decodeStreamingResponse(data: String): OpenAIChatCompletionStreamResponse {
        val response = super.decodeStreamingResponse(data)
        response.usage?.completionTokensDetails?.reasoningTokens?.let { onReasoningTokens?.invoke(it) }
        // Read reasoning deltas directly because Koog omits them from Chat Completions stream frames.
        if (response.choices.isNotEmpty()) {
            val chunk = Json.parseToJsonElement(data) as? JsonObject
            val first = (chunk?.get("choices") as? JsonArray)?.firstOrNull() as? JsonObject
            val delta = first?.get("delta") as? JsonObject
            val reasoning = listOf("reasoning_content", "reasoning").firstNotNullOfOrNull { field ->
                (delta?.get(field) as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotEmpty() }?.content
            }
            reasoning?.let(onReasoningDelta)
        }
        return response
    }

    override fun processStreamingResponse(response: Flow<OpenAIChatCompletionStreamResponse>) =
        super.processStreamingResponse(response.map { chunk ->
            // An empty content placeholder must not flush a tool call that Koog is still assembling.
            if (chunk.choices.none { it.delta.content == "" }) return@map chunk
            OpenAIChatCompletionStreamResponse(
                choices = chunk.choices.map { choice ->
                    val delta = choice.delta
                    if (delta.content != "") choice else OpenAIStreamChoice(
                        delta = OpenAIStreamDelta(refusal = delta.refusal, role = delta.role, toolCalls = delta.toolCalls),
                        finishReason = choice.finishReason,
                        index = choice.index,
                        logprobs = choice.logprobs,
                    )
                },
                created = chunk.created,
                id = chunk.id,
                model = chunk.model,
                serviceTier = chunk.serviceTier,
                systemFingerprint = chunk.systemFingerprint,
                objectType = chunk.objectType,
                usage = chunk.usage,
            )
        })
}

private val privateModelLogger = object : KLogger {
    override val name = "pace.model"
    override fun isLoggingEnabledFor(level: Level, marker: Marker?) = false
    override fun at(level: Level, marker: Marker?, block: KLoggingEventBuilder.() -> Unit) = Unit
}

// Koog can include prompts and upstream error bodies in its own diagnostic logs.
private val configureKoogLogging by lazy {
    val previous = KotlinLoggingConfiguration.loggerFactory
    KotlinLoggingConfiguration.loggerFactory = object : KLoggerFactory {
        override fun logger(name: String): KLogger =
            if (name.startsWith("ai.koog")) privateModelLogger else previous.logger(name)
    }
}
