package com.pace.app.core.time

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceCalendarTest {
    @Test
    fun localDateUsesCurrentDeviceZone() {
        val clock = Clock.fixed(Instant.parse("2026-12-03T23:30:00Z"), ZoneOffset.UTC)
        var zone = ZoneId.of("Asia/Shanghai")
        val calendar = DeviceCalendar(clock) { zone }

        assertEquals(LocalDate.of(2026, 12, 4), calendar.today())
        zone = ZoneId.of("Asia/Tokyo")
        val sameLocalDate = calendar.currentDay()
        assertEquals(LocalDate.of(2026, 12, 4), sameLocalDate.date)
        assertEquals(zone, sameLocalDate.zone)
        zone = ZoneId.of("America/Los_Angeles")
        assertEquals(LocalDate.of(2026, 12, 3), calendar.today())
    }

    @Test
    fun dayRefreshUsesOneTimeSampleAtTheEndOfTheYear() {
        val before = Instant.parse("2026-12-31T15:59:59.999Z")
        var reads = 0
        val clock = object : Clock() {
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId): Clock = Clock.fixed(before, zone)
            override fun instant(): Instant = before.plusMillis((reads++).toLong())
        }
        val calendar = DeviceCalendar(clock) { ZoneId.of("Asia/Shanghai") }

        val lastDay = calendar.currentDay()
        assertEquals(LocalDate.of(2026, 12, 31), lastDay.date)
        assertEquals(1L, lastDay.millisUntilNextDay)
        val newYear = calendar.currentDay()
        assertEquals(LocalDate.of(2027, 1, 1), newYear.date)
        assertEquals(86_400_000L, newYear.millisUntilNextDay)
        assertEquals(2, reads)
    }

    @Test
    fun nextLocalDayAccountsForDaylightSavingChanges() {
        val zone = ZoneId.of("America/Los_Angeles")
        val cases = listOf(LocalDate.of(2026, 3, 8) to 23L, LocalDate.of(2026, 11, 1) to 25L)
        cases.forEach { (date, hours) ->
            val clock = Clock.fixed(date.atStartOfDay(zone).toInstant(), ZoneOffset.UTC)
            val day = DeviceCalendar(clock) { zone }.currentDay()
            assertEquals(date, day.date)
            assertEquals(hours * 3_600_000L, day.millisUntilNextDay)
        }
    }
}
