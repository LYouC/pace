package com.pace.app.feature.task.agent

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class FakeModelTransportTest {
    @Test
    fun fakeModelStreamsDeterministicFragments() = runBlocking {
        val result = FakeModelTransport().stream().toList()

        assertEquals(listOf("可以先", "选一个能开始的步骤。"), result)
    }
}
