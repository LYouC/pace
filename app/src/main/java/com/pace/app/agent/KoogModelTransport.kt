package com.pace.app.agent

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.http.client.KoogHttpClient
import ai.koog.http.client.KoogHttpClientException
import ai.koog.http.client.ktor.KtorKoogHttpClient
import ai.koog.prompt.Prompt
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
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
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
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.Buffer

internal class ModelFailure(
    message: String,
    val retryable: Boolean = false,
    val retryAfterMillis: Long? = null,
) : IOException(message)

internal class KoogModelTransport(
    private val backend: OkHttpClient = OkHttpClient(),
) {
    init {
        configureKoogLogging
    }

    fun executor(
        credentials: ModelCredentials,
        onPreview: (String) -> Unit,
        onRequest: ((String) -> Unit)?,
        onRetry: (Int) -> Unit,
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
        val streamingClient = object : PaceOpenAiClient(settings, httpClient) {
            override fun close() {
                super.close()
                ktor.close()
            }

            override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>) = try {
                retryAfter = null
                readResponse(this, prompt, model, tools, onPreview)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val classified = failure as? ModelFailure ?: safeFailure(failure, retryAfter)
                lastFailure = classified
                throw classified
            }
        }
        val retryingClient = streamingClient.toRetryingClient(
            RetryConfig(
                maxAttempts = 4,
                initialDelay = 250.milliseconds,
                retryablePatterns = listOf(RetryablePattern.Custom {
                    retryCount < 3 && lastFailure?.retryable == true
                }),
                retryAfterExtractor = {
                    onRetry(++retryCount)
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
        onPreview: (String) -> Unit,
    ): Message.Assistant {
        val frames = mutableListOf<StreamFrame>()
        val preview = StringBuilder()
        var hasToolCall = false
        client.executeStreaming(prompt, model, tools).collect { frame ->
            when (frame) {
                is StreamFrame.TextDelta -> if (!hasToolCall) {
                    preview.append(frame.text)
                    onPreview(preview.toString())
                }
                is StreamFrame.ToolCallDelta -> if (!hasToolCall) {
                    hasToolCall = true
                    onPreview("")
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

private open class PaceOpenAiClient(settings: OpenAIClientSettings, httpClient: KoogHttpClient) : OpenAILLMClient(
    settings = settings,
    httpClient = httpClient,
) {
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
