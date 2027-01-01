package com.pace.app.feature.diary

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class DiaryCalendarTest {
    @Test fun sundayFirstLeapSixWeeksAndCrossYear() {
        val leap = YearMonth.of(2024, 2)
        assertEquals(29, leap.weeks(emptySet()).flatten().filterNotNull().size)
        assertEquals(leap.atDay(1), leap.weeks(emptySet())[0][4]?.date)
        assertEquals(6, YearMonth.of(2026, 5).weeks(emptySet()).size)
        val today = LocalDate.of(2027, 1, 1)
        assertEquals("周五", today.weekday)
        assertEquals("今天", today.heading(today))
        assertEquals("1月2日", today.plusDays(1).heading(today))
        assertEquals("2026年12月31日", today.minusDays(1).heading(today))
    }

    @Test fun choosesLatestAndJoinsOnlyNeighboursInTheSameWeekAndMonth() {
        val month = YearMonth.of(2026, 12)
        val days = listOf(3, 10, 14, 28, 29).map(month::atDay).toSet()
        assertEquals(month.atDay(29), month.selection(days))
        assertEquals(month.plusMonths(1).atDay(1), month.plusMonths(1).selection(days))
        val cells = month.weeks(days).flatten().filterNotNull()
        assertEquals(listOf(28), cells.filter { it.joinRight }.map { it.date.dayOfMonth })
        assertEquals(listOf(29), cells.filter { it.joinLeft }.map { it.date.dayOfMonth })
        val all = (-1L..32L).map { month.atDay(1).plusDays(it) }.toSet()
        val weeks = month.weeks(all)
        for (week in weeks) {
            assertFalse(week.filterNotNull().first().joinLeft)
            assertFalse(week.filterNotNull().last().joinRight)
        }
    }
}
