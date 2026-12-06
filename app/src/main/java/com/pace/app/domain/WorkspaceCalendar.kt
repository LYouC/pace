package com.pace.app.domain

import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

internal data class DeviceDay(val date: LocalDate, val zone: ZoneId, val millisUntilNextDay: Long)

internal class WorkspaceCalendar(
    private val clock: Clock,
    private val deviceZone: () -> ZoneId,
) {
    fun now(): ZonedDateTime = clock.instant().atZone(deviceZone())

    fun today(): LocalDate = now().toLocalDate()

    fun currentDay(): DeviceDay {
        val moment = now()
        val date = moment.toLocalDate()
        val nextDay = date.plusDays(1).atStartOfDay(moment.zone).toInstant()
        val remaining = Duration.between(moment.toInstant(), nextDay)
        return DeviceDay(date, moment.zone, remaining.toMillis().coerceAtLeast(1L))
    }
}
