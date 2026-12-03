package com.pace.app.domain

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

internal class WorkspaceCalendar(
    private val clock: Clock,
    private val deviceZone: () -> ZoneId,
) {
    fun today(): LocalDate = LocalDate.ofInstant(clock.instant(), deviceZone())
}
