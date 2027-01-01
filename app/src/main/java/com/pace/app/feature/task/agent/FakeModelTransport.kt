package com.pace.app.feature.task.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow

internal class FakeModelTransport(
    private val fragments: List<String> = listOf("可以先", "选一个能开始的步骤。"),
    private val fragmentDelayMillis: Long = 0L,
) {
    fun stream() = flow {
        for (fragment in fragments) {
            delay(fragmentDelayMillis)
            emit(fragment)
        }
    }
}
