package com.pace.app.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow

internal class FakeModelTransport(
    private val fragments: List<String> = listOf("可以先", "选一个能开始的步骤。"),
    private val fragmentDelayMillis: Long = 0L,
) : ModelTransport {
    override fun stream(userMessage: String) = flow {
        for (fragment in fragments) {
            delay(fragmentDelayMillis)
            emit(fragment)
        }
    }
}
