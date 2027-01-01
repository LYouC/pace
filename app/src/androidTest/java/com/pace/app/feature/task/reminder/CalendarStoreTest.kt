package com.pace.app.feature.task.reminder

import android.content.ContentUris
import android.content.ContentValues
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.PaceApplication
import com.pace.app.feature.task.domain.CalendarReminder
import com.pace.app.feature.task.domain.RepeatFrequency
import com.pace.app.feature.task.domain.RepeatRule
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class CalendarStoreTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PaceApplication
    private val resolver = app.contentResolver
    private val name = "pace-test-" + UUID.randomUUID()
    private val local = Calendars.CONTENT_URI.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, name)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()

    private fun createCalendar(): Long {
        val values = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, name)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, name)
            put(Calendars.CALENDAR_DISPLAY_NAME, name)
            put(Calendars.OWNER_ACCOUNT, name)
            put(Calendars.CALENDAR_COLOR, 0xff336699.toInt())
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.VISIBLE, 1)
            put(Calendars.SYNC_EVENTS, 1)
        }
        return ContentUris.parseId(requireNotNull(resolver.insert(local, values)))
    }

    @Test fun actualCalendarInstancesAlertsAndOwnership() {
        assumeTrue(app.hasCalendarAccess())
        val id = createCalendar()
        try {
            val store = CalendarStore(app, UUID.randomUUID().toString())
            val calendar = store.calendars().single { it.id == id }
            val other = CalendarStore(app, UUID.randomUUID().toString())
            val zone = ZoneId.systemDefault()
            val monday = LocalDate.now().plusDays(7).with(DayOfWeek.MONDAY).atTime(9, 0)
            fun instances() = buildList {
                val range = Instances.CONTENT_URI.buildUpon()
                ContentUris.appendId(range, monday.minusHours(1).atZone(zone).toInstant().toEpochMilli())
                ContentUris.appendId(range, monday.plusDays(15).atZone(zone).toInstant().toEpochMilli())
                resolver.query(range.build(), arrayOf(Instances.BEGIN, Instances.EVENT_ID),
                    "calendar_id=?", arrayOf(id.toString()), "begin")!!.use { rows ->
                    while (rows.moveToNext()) add(rows.getLong(0) to rows.getLong(1))
                }
            }
            val once = CalendarReminder("one", "测试", monday.plusMinutes(5))
            val weekly = CalendarReminder("weekly", "每周", monday,
                RepeatRule(RepeatFrequency.Weekly, setOf(DayOfWeek.MONDAY)), setOf(monday.plusDays(7)))
            other.reconcile(calendar, listOf(once), zone)
            val original = instances().single()
            store.reconcile(calendar, listOf(weekly), zone)
            val saved = instances()
            assertEquals(3, saved.size)
            assertEquals(monday.plusDays(14).atZone(zone).toInstant().toEpochMilli(), saved.last().first)
            store.reconcile(calendar, listOf(weekly), zone)
            assertEquals(saved, instances())
            resolver.delete(Reminders.CONTENT_URI, "event_id=?", arrayOf(saved.first().second.toString()))
            store.reconcile(calendar, listOf(weekly), zone)
            assertEquals(3, instances().size)
            store.reconcile(calendar, listOf(once.copy(start = monday.plusHours(2))), zone)
            assertEquals(2, instances().size)
            val start = monday.toLocalDate()
            val range = RepeatRule(RepeatFrequency.DateRange, start = start, end = start.plusDays(2))
            store.reconcile(calendar, listOf(CalendarReminder("range", "三天", monday, range)), zone)
            assertEquals(4, instances().size)
            assertEquals(monday.plusDays(2).atZone(zone).toInstant().toEpochMilli(), instances().last().first)
            store.reconcile(null, emptyList(), zone)
            assertEquals(listOf(original), instances())
        } finally {
            resolver.delete(ContentUris.withAppendedId(local, id), null, null)
        }
    }
}
