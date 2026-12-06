package com.pace.app.agent

import com.pace.app.data.ModelCredentials
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.BufferedSource

internal class ModelFailure(
    message: String,
    val retryable: Boolean = false,
    cause: Throwable? = null,
    val retryAfterMillis: Long? = null,
) : IOException(message, cause)

internal sealed interface ModelDelta {
    data class Text(val value: String) : ModelDelta
    data class Tool(val index: Int, val id: String?, val name: String?, val arguments: String?) : ModelDelta
}

internal class OpenAiModelTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(50, TimeUnit.SECONDS)
        .callTimeout(115, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build(),
) {
    fun stream(
        credentials: ModelCredentials,
        messages: List<JsonObject>,
        tools: List<JsonObject> = emptyList(),
        onRequest: ((String) -> Unit)? = null,
    ): Flow<ModelDelta> = callbackFlow {
        val base = credentials.settings.address.toHttpUrl()
        val target = if (base.encodedPath.trimEnd('/').endsWith("/chat/completions")) base else {
            base.newBuilder().apply {
                if (base.encodedPath.endsWith('/')) removePathSegment(base.pathSegments.lastIndex)
                addPathSegments("chat/completions")
            }.build()
        }
        val payload = buildJsonObject {
            put("model", credentials.settings.model)
            put("messages", JsonArray(messages))
            put("stream", true)
            if (tools.isNotEmpty()) put("tools", JsonArray(tools))
        }
        val request = Request.Builder()
            .url(target)
            .header("Authorization", "Bearer ${credentials.key}")
            .header("Accept", "text/event-stream")
            .post(ModelRequestBody(payload.toString().toRequestBody("application/json".toMediaType())))
            .build()
        if (onRequest != null) {
            val key = credentials.key
            val safePayload = if (key.isEmpty()) payload else payload.redact(key, JsonPrimitive(key).toString().removeSurrounding("\""))
            onRequest(requestPreviewJson.encodeToString(JsonElement.serializer(), safePayload))
        }
        val call = client.newCall(request)
        val responseReleased = AtomicBoolean()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val tlsError = e is SSLHandshakeException || e is SSLPeerUnverifiedException
                close(
                    ModelFailure(
                        if (tlsError) "无法验证模型服务的 HTTPS 证书" else "无法连接模型服务",
                        retryable = !tlsError,
                        cause = e,
                    ),
                )
            }

            override fun onResponse(call: Call, response: Response) {
                val failure = try {
                    response.use {
                        if (!response.isSuccessful) throw failureFor(response)
                        val body = response.body ?: throw ModelFailure("模型服务未返回内容")
                        val subtype = body.contentType()?.subtype
                        if (subtype == "json" || subtype?.endsWith("+json") == true || subtype == "html") {
                            throw ModelFailure("模型服务未返回流式回复，请检查服务地址")
                        }
                        readEvents(body.source(), call) { trySendBlocking(it) }
                    }
                    null
                } catch (failure: ModelFailure) {
                    failure
                } catch (_: IOException) {
                    ModelFailure("模型连接中断，可以重试", retryable = true)
                } catch (_: SerializationException) {
                    ModelFailure("模型返回了无法读取的流式数据")
                } catch (_: IllegalArgumentException) {
                    ModelFailure("模型返回了无法读取的流式数据")
                }
                responseReleased.set(true)
                close(failure)
            }
        })
        awaitClose { if (!responseReleased.get()) call.cancel() }
    }

    private val requestPreviewJson = Json { prettyPrint = true }

    private fun JsonElement.redact(key: String, encodedKey: String): JsonElement = when (this) {
        is JsonObject -> JsonObject(mapValues { it.value.redact(key, encodedKey) })
        is JsonArray -> JsonArray(map { it.redact(key, encodedKey) })
        is JsonPrimitive -> if (isString) {
            JsonPrimitive(content.replace(encodedKey, "[已隐藏]").replace(key, "[已隐藏]"))
        } else this
    }

    private fun readEvents(source: BufferedSource, call: Call, emit: (ModelDelta) -> Unit) {
        val data = StringBuilder()
        var receivedTool = false
        while (!call.isCanceled()) {
            val line = source.readUtf8Line() ?: break
            if (line.startsWith("data:")) {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.removePrefix("data:").removePrefix(" "))
            }
            if (line.isNotEmpty() || data.isEmpty()) continue
            val event = data.toString()
            data.clear()
            if (event == "[DONE]") return
            val reason = parseEvent(event) { delta ->
                if (delta is ModelDelta.Tool) receivedTool = true
                emit(delta)
            }
            when (reason) {
                null -> continue
                "stop" -> return
                "tool_calls" -> {
                    if (!receivedTool) throw ModelFailure("模型未返回工具调用")
                    return
                }
                "length", "content_filter" -> throw ModelFailure("模型回复未完整生成")
                else -> throw ModelFailure("模型返回了不支持的结束状态")
            }
        }
        if (!call.isCanceled()) throw ModelFailure("模型回复中断，可以重试", retryable = true)
    }

    private fun failureFor(response: Response): ModelFailure {
        val code = response.code
        return when {
            (code == 403 || code == 429) && quotaExhausted(response) ->
                ModelFailure("模型服务额度不足，请检查服务账户的额度")
            code == 401 || code == 403 -> ModelFailure("模型服务鉴权失败，请检查 API Key")
            code == 429 -> ModelFailure("模型服务限流（HTTP 429），请稍后重试", retryable = true,
                retryAfterMillis = retryAfter(response))
            code in setOf(408, 425) || code in 500..599 -> ModelFailure("模型服务暂时不可用（HTTP $code）", retryable = true,
                retryAfterMillis = retryAfter(response))
            else -> ModelFailure("模型服务未接受请求（HTTP $code）")
        }
    }

    private fun quotaExhausted(response: Response): Boolean {
        val subtype = response.body?.contentType()?.subtype
        if (subtype != null && subtype != "json" && !subtype.endsWith("+json")) return false
        val payload = try {
            Json.parseToJsonElement(response.peekBody(4_096).string()) as? JsonObject
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return false
        val error = payload["error"] as? JsonObject
        return (error?.get("code") ?: payload["code"]) == JsonPrimitive("insufficient_quota")
    }

    private fun retryAfter(response: Response): Long? {
        val value = response.header("Retry-After")?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (value.all { it in '0'..'9' }) {
            val seconds = value.toLongOrNull() ?: return Long.MAX_VALUE
            return seconds.coerceAtMost(Long.MAX_VALUE / 1_000) * 1_000
        }
        val deadline = response.headers.getInstant("Retry-After") ?: return null
        val base = response.headers.getInstant("Date") ?: Instant.now()
        return (deadline.toEpochMilli() - base.toEpochMilli()).coerceAtLeast(0)
    }

    private fun parseEvent(data: String, emit: (ModelDelta) -> Unit): String? {
        val event = Json.parseToJsonElement(data) as? JsonObject ?: invalidEvent()
        if (event.nonNull("error") != null) throw ModelFailure("模型服务返回错误")
        val choices = event["choices"] as? JsonArray ?: invalidEvent()
        val first = choices.firstOrNull() ?: return null
        val choice = first as? JsonObject ?: invalidEvent()
        val delta = choice.nonNull("delta")?.let { it as? JsonObject ?: invalidEvent() }
        if (delta?.nonNull("function_call") != null) invalidEvent()
        val fragments = delta?.nonNull("tool_calls")?.let { it as? JsonArray ?: invalidEvent() }.orEmpty().map { fragment ->
            val block = fragment as? JsonObject ?: invalidEvent()
            val function = block.nonNull("function")?.let { it as? JsonObject ?: invalidEvent() }
            val index = (block["index"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                ?.takeIf { it >= 0 } ?: invalidEvent()
            ModelDelta.Tool(index, block.stringField("id"), function?.stringField("name"), function?.stringField("arguments"))
        }
        val text = delta?.stringField("content")
        val reason = choice.stringField("finish_reason")
        if (!text.isNullOrEmpty()) emit(ModelDelta.Text(text))
        fragments.forEach(emit)
        return reason
    }

    private fun JsonObject.nonNull(key: String) = this[key]?.takeUnless { it == JsonNull }

    private fun JsonObject.stringField(key: String): String? = nonNull(key)?.let { field ->
        (field as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalidEvent()
    }

    private fun invalidEvent(): Nothing = throw ModelFailure("模型返回了无法读取的流式数据")

    // Only the turn coordinator can retry model requests.
    private class ModelRequestBody(private val delegate: RequestBody) : RequestBody() {
        override fun contentType() = delegate.contentType()
        override fun contentLength() = delegate.contentLength()
        override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
        override fun isOneShot() = true
    }
}
