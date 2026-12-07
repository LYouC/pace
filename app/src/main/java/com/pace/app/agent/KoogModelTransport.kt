package com.pace.app.agent

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.http.client.KoogHttpClient
import ai.koog.http.client.KoogHttpClientException
import ai.koog.http.client.okhttp.fromOkHttpClient
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.base.OpenAICompatibleToolDescriptorSchemaGenerator
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIStreamChoice
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIStreamDelta
import ai.koog.prompt.executor.clients.openai.models.OpenAIChatCompletionStreamResponse
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.streaming.IncompleteStreamException
import ai.koog.prompt.streaming.StreamFrame
import com.pace.app.data.ModelCredentials
import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.KLoggerFactory
import io.github.oshai.kotlinlogging.KLoggingEventBuilder
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import io.github.oshai.kotlinlogging.Marker
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.Buffer

internal class ModelFailure(
    message: String,
    val retryable: Boolean = false,
    val retryAfterMillis: Long? = null,
) : IOException(message)

internal class AgentTool(
    name: String,
    description: String,
    val schema: JsonObject,
) : ToolDescriptor(name, description)

internal class KoogModelTransport(
    private val backend: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(50, TimeUnit.SECONDS)
        .callTimeout(115, TimeUnit.SECONDS)
        .build(),
) {
    init {
        configureKoogLogging
    }

    fun stream(
        credentials: ModelCredentials,
        prompt: Prompt,
        tools: List<AgentTool>,
        onRequest: ((String) -> Unit)? = null,
    ): Flow<StreamFrame> = flow {
        val address = credentials.settings.address.toHttpUrl()
        val target = if (address.encodedPath.trimEnd('/').endsWith("/chat/completions")) address
            else (address.toString().trimEnd('/') + "/chat/completions").toHttpUrl()
        var retryAfter: String? = null
        val client = backend.newBuilder()
            .dispatcher(Dispatcher())
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .addNetworkInterceptor { chain ->
                // Koog provides serialized JSON as a string. Some compatible services require the JSON media type.
                val request = chain.request().newBuilder().header("Content-Type", "application/json; charset=utf-8").build()
                chain.proceed(request)
            }
            .addInterceptor { chain ->
                val request = chain.request().newBuilder().header("Authorization", "Bearer ${credentials.key}").build()
                if (onRequest != null) {
                    val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
                    val escapedKey = Json.encodeToString(credentials.key).removeSurrounding("\"")
                    onRequest(body.replace(escapedKey, "[已隐藏]").replace(credentials.key, "[已隐藏]"))
                }
                chain.proceed(request).also { retryAfter = it.header("Retry-After") }
            }
            .build()
        val httpClient = KoogHttpClient.fromOkHttpClient("pace", privateModelLogger, client)
        val modelClient = PaceOpenAiClient(OpenAIClientSettings(chatCompletionsPath = target.toString()), httpClient)
        val model = LLModel(
            LLMProvider.OpenAI, credentials.settings.model,
            listOf(LLMCapability.Completion, LLMCapability.Tools, LLMCapability.OpenAIEndpoint.Completions),
        )
        try {
            modelClient.executeStreaming(prompt, model, tools).collect { frame ->
                if (frame is StreamFrame.End) {
                    when (frame.finishReason) {
                        "stop", "tool_calls" -> Unit
                        null -> throw ModelFailure("模型回复中断，可以重试", retryable = true)
                        "length", "content_filter" -> throw ModelFailure("模型回复未完整生成")
                        else -> throw ModelFailure("模型返回了不支持的结束状态")
                    }
                }
                emit(frame)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ModelFailure) {
            throw failure
        } catch (failure: Exception) {
            throw safeFailure(failure, retryAfter)
        } finally {
            httpClient.close()
        }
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

private class PaceOpenAiClient(settings: OpenAIClientSettings, httpClient: KoogHttpClient) : OpenAILLMClient(
    settings = settings,
    httpClient = httpClient,
    toolsConverter = object : OpenAICompatibleToolDescriptorSchemaGenerator() {
        override fun generate(toolDescriptor: ToolDescriptor): JsonObject =
            (toolDescriptor as AgentTool).schema
    },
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
