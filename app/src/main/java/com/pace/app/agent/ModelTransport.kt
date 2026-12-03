package com.pace.app.agent

import kotlinx.coroutines.flow.Flow

internal interface ModelTransport {
    fun stream(userMessage: String): Flow<String>
}
