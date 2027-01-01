package com.pace.app.feature.diary

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val weekdays = "日一二三四五六"
internal val LocalDate.weekday get() = "周" + weekdays[dayOfWeek.value % 7]
internal val LocalDate.monthDay get() = "${monthValue}月${dayOfMonth}日"
internal val LocalDate.fullDate get() = "${year}年$monthDay"
internal val diaryTime: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

internal fun LocalDate.heading(today: LocalDate) = when {
    this == today -> "今天"
    year == today.year -> monthDay
    else -> fullDate
}

internal fun YearMonth.selection(written: Set<LocalDate>): LocalDate =
    (lengthOfMonth() downTo 1).firstOrNull { atDay(it) in written }?.let(::atDay) ?: atDay(1)

internal data class CalendarDay(
    val date: LocalDate,
    val written: Boolean,
    val joinLeft: Boolean,
    val joinRight: Boolean,
)

internal fun YearMonth.weeks(written: Set<LocalDate>): List<List<CalendarDay?>> {
    val offset = atDay(1).dayOfWeek.value % 7
    val count = lengthOfMonth()
    val cells = (offset + count + 6) / 7 * 7
    return List(cells) { index ->
        val day = index - offset + 1
        if (day !in 1..count) return@List null
        val date = atDay(day)
        val marked = date in written
        CalendarDay(
            date, marked,
            marked && day > 1 && index % 7 != 0 && date.minusDays(1) in written,
            marked && day < count && index % 7 != 6 && date.plusDays(1) in written,
        )
    }.chunked(7)
}
