package com.pace.app

import com.pace.app.agent.FakeModelTransport
import com.pace.app.agent.ModelTransport
import com.pace.app.data.InMemoryWorkspace
import com.pace.app.data.WorkspaceRepository
import com.pace.app.domain.WorkspaceCalendar
import java.time.Clock
import java.time.ZoneId

internal class AppContainer(
    val workspace: WorkspaceRepository = InMemoryWorkspace(),
    val calendar: WorkspaceCalendar = WorkspaceCalendar(Clock.systemUTC(), ZoneId::systemDefault),
    val modelTransport: ModelTransport = FakeModelTransport(),
)
