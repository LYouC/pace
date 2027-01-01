package com.pace.app.feature.diary

import ai.koog.prompt.dsl.prompt
import com.pace.app.core.model.KoogModelTransport
import com.pace.app.core.model.ModelCredentials
import com.pace.app.core.model.ReplyActivity
import com.pace.app.core.model.requestModel
import com.pace.app.core.model.requestParams
import java.time.LocalDate
import kotlinx.coroutines.withTimeoutOrNull

private val lines = listOf(
    "慢慢来，今天也有自己的节奏。",
    "风吹过树梢，留下一点安静。",
    "有些小事，写下来就有了回声。",
    "此刻的心情，几行字也装得下。",
    "平常的一天，也有值得记住的光。",
    "这里留了一页空白，等你落笔。",
    "窗外有风，心里有一小片晴天。",
)

internal fun LocalDate.greeting(cached: Greeting?) = cached?.takeIf { it.day == this }?.line
    ?: lines[Math.floorMod(toEpochDay(), lines.size)]

internal const val GreetingRequest = "写一句平静、温柔、自然的中文问候，像朋友间的轻声鼓励。限二十字以内，只输出这一句话，不要引号或解释。"

internal suspend fun generateGreeting(
    credentials: ModelCredentials,
    transport: KoogModelTransport = KoogModelTransport(),
): String? = withTimeoutOrNull(30_000) {
    val request = prompt("greeting", credentials.requestParams()) { user(GreetingRequest) }
    var reply: String? = null
    transport.executor(credentials, onPreview = {
        reply = (it.activity as? ReplyActivity.Writing)?.text
    }, onRequest = null, retryRequests = false).use {
        it.execute(request, credentials.requestModel(), tools = emptyList())
    }
    reply?.trim()?.takeIf { it.length in 1..40 && it.none(Char::isISOControl) }
}
