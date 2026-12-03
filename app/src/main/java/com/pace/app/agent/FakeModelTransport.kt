package com.pace.app.agent

import kotlinx.coroutines.flow.asFlow

internal class FakeModelTransport(
    private val fragments: List<String> = listOf("可以先", "选一个能开始的步骤。"),
) : ModelTransport {
    override fun stream(userMessage: String) = fragments.asFlow()
}
