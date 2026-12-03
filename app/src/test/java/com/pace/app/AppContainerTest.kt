package com.pace.app

import com.pace.app.domain.WorkspaceCalendar
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppContainerTest {
    @Test
    fun workspaceStartsEmpty() {
        assertTrue(AppContainer().workspace.snapshot.value.taskTitles.isEmpty())
    }

    @Test
    fun localDateUsesCurrentDeviceZone() {
        val clock = Clock.fixed(Instant.parse("2026-12-03T23:30:00Z"), ZoneOffset.UTC)
        var zone = ZoneId.of("Asia/Shanghai")
        val calendar = WorkspaceCalendar(clock) { zone }

        assertEquals(LocalDate.of(2026, 12, 4), calendar.today())
        zone = ZoneId.of("America/Los_Angeles")
        assertEquals(LocalDate.of(2026, 12, 3), calendar.today())
    }

    @Test
    fun fakeModelStreamsDeterministicFragments() = runBlocking {
        val result = AppContainer().modelTransport.stream("帮我开始").toList()

        assertEquals(listOf("可以先", "选一个能开始的步骤。"), result)
    }
}
