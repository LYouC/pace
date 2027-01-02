package com.pace.app.feature.ledger

import ai.koog.prompt.dsl.prompt
import com.pace.app.core.model.KoogModelTransport
import com.pace.app.core.model.ModelCredentials
import com.pace.app.core.model.ReplyActivity
import com.pace.app.core.model.requestModel
import com.pace.app.core.model.requestParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

// Each stroke is a list of x,y pairs. No SVG markup or executable content.
internal fun strokes(value: String): List<List<Int>>? {
    if (value.length !in 7..640) return null
    val lines = value.split(';')
    if (lines.size > 12) return null
    return lines.map { line ->
        val points = line.trim().split(Regex("[ ,]+")).map { it.toIntOrNull()?.takeIf { n -> n in 1..23 } ?: return null }
        if (points.size !in 4..64 || points.size % 2 != 0) return null
        points
    }
}

internal suspend fun drawIcon(
    name: String, credentials: ModelCredentials, transport: KoogModelTransport = KoogModelTransport(),
): String? = withTimeoutOrNull(15_000) {
    val request = prompt("ledger-icon", credentials.requestParams()) {
        system("""
            为用户给出的分类名绘制简洁易认的线条图标。只输出折线坐标，整数在 1 到 23，中心 12,12。
            每条线用空格分隔多个 x,y 点，线间以英文分号隔开，最多12条。不要代码块或解释。
            例如房子：3,11 12,3 21,11;5,10 5,21 19,21 19,10;10,21 10,15 14,15 14,21
        """.trimIndent())
        user(name)
    }
    var result: String? = null
    try {
        transport.executor(credentials, {
            result = (it.activity as? ReplyActivity.Writing)?.text
        }, null, retryRequests = false).use {
            it.execute(request, credentials.requestModel(), tools = emptyList())
        }
        result?.trim()?.takeIf { strokes(it) != null }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }
}
