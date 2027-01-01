package com.pace.app.feature.task.reminder

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import com.pace.app.feature.task.domain.CalendarReminder
import com.pace.app.feature.task.domain.RepeatFrequency
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val calendarPermissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
internal fun Context.hasCalendarAccess() = calendarPermissions.all {
    checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
}

internal data class ReminderCalendar(val id: Long, val account: String, val type: String, val name: String) {
    val label get() = if (type == CalendarContract.ACCOUNT_TYPE_LOCAL) "$name · 本机" else "$name · $account"
}

internal class CalendarStore(context: Context, owner: String) {
    private val resolver = context.contentResolver
    private val packageName = context.packageName
    private val prefix = "pace://calendar/$owner/"

    fun calendars() = buildList {
        val fields = arrayOf(Calendars._ID, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE,
            Calendars.CALENDAR_DISPLAY_NAME, Calendars.ALLOWED_REMINDERS, Calendars.MAX_REMINDERS)
        val selection = "${Calendars.VISIBLE}=1 AND ${Calendars.SYNC_EVENTS}=1 AND " +
            "${Calendars.CALENDAR_ACCESS_LEVEL}>=${Calendars.CAL_ACCESS_CONTRIBUTOR}"
        checkNotNull(resolver.query(Calendars.CONTENT_URI, fields, selection, null, null)).use { rows ->
            while (rows.moveToNext()) {
                val methods = rows.getString(4)
                if (!methods.isNullOrBlank() && Reminders.METHOD_ALERT.toString() !in methods.split(',')) continue
                if (!rows.isNull(5) && rows.getInt(5) == 0) continue
                add(ReminderCalendar(rows.getLong(0), rows.getString(1), rows.getString(2), rows.getString(3)))
            }
        }
    }

    private data class Event(
        val calendar: Long, val key: String, val title: String, val start: Long, val zone: String,
        val recurrence: String?, val exclusions: String?,
    )

    private fun event(calendar: Long, rule: CalendarReminder, zone: ZoneId): Event {
        fun utc(at: LocalDateTime) = utcDate.format(at.atZone(zone).toInstant())
        val repeat = rule.repeat
        val recurrence = when (repeat?.frequency) {
            null -> null
            RepeatFrequency.Daily -> "FREQ=DAILY"
            RepeatFrequency.Weekly -> "FREQ=WEEKLY;BYDAY=" +
                repeat.weekdays.sorted().joinToString(",") { it.name.take(2) }
            RepeatFrequency.DateRange -> "FREQ=DAILY;UNTIL=" +
                utc(requireNotNull(repeat.end).atTime(23, 59, 59))
        }
        return Event(calendar, prefix + Uri.encode(rule.id), rule.title,
            rule.start.atZone(zone).toInstant().toEpochMilli(), zone.id, recurrence,
            rule.exclude.takeIf { it.isNotEmpty() }?.joinToString(",") { utc(it) })
    }

    // Never read unrelated event details. Only this installation's marked rows can be removed.
    private val owned = "${Events.CUSTOM_APP_PACKAGE}=? AND ${Events.CUSTOM_APP_URI} LIKE ? AND ${Events.DELETED}=0"
    private val args = arrayOf(packageName, "$prefix%")

    private fun events(): Map<Long, Event> = buildMap {
        val fields = arrayOf(Events._ID, Events.CALENDAR_ID, Events.CUSTOM_APP_URI, Events.TITLE,
            Events.DTSTART, Events.EVENT_TIMEZONE, Events.RRULE, Events.EXDATE)
        checkNotNull(resolver.query(Events.CONTENT_URI, fields, owned, args, null)).use { rows ->
            while (rows.moveToNext()) {
                put(rows.getLong(0), Event(rows.getLong(1), rows.getString(2), rows.getString(3).orEmpty(),
                    rows.getLong(4), rows.getString(5).orEmpty(), rows.getString(6), rows.getString(7)))
            }
        }
    }

    private fun alerted(ids: Set<Long>) = buildSet {
        for (chunk in ids.chunked(300)) {
            val selection = "${Reminders.EVENT_ID} IN (${chunk.joinToString()}) AND " +
                "${Reminders.MINUTES}=0 AND ${Reminders.METHOD}=${Reminders.METHOD_ALERT}"
            checkNotNull(resolver.query(Reminders.CONTENT_URI, arrayOf(Reminders.EVENT_ID), selection, null, null))
                .use { rows -> while (rows.moveToNext()) add(rows.getLong(0)) }
        }
    }

    fun reconcile(calendar: ReminderCalendar?, rules: List<CalendarReminder>, zone: ZoneId) {
        val existing = events()
        val desired = mutableSetOf<Event>()
        if (calendar != null) {
            val now = System.currentTimeMillis()
            val localNow = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
            val previous = existing.values.associateBy { it.key }
            for (rule in rules) {
                val next = event(calendar.id, rule, zone)
                val old = previous[next.key]
                // Advancing to the next occurrence alone must not delete a ringing series.
                val today = localNow.toLocalDate()
                val time = rule.start.toLocalTime()
                val naturalNext = rule.repeat?.next(if (today.atTime(time) > localNow) today else today.plusDays(1))
                desired += if (naturalNext == rule.start.toLocalDate() && old != null && old.start < now &&
                    Instant.ofEpochMilli(old.start).atZone(zone).toLocalTime() == time &&
                    old.copy(start = next.start) == next) old else next
            }
            // Calendar delivery may lag the pace broadcast. Leave recent one-offs in place.
            val keys = desired.mapTo(hashSetOf()) { it.key }
            desired += existing.values.filter { it.calendar == calendar.id && it.key !in keys &&
                it.recurrence == null && it.start in (now - 3_600_000L)..now }
        }
        val missing = desired.toMutableSet()
        val alerts = alerted(existing.keys)
        val operations = arrayListOf<ContentProviderOperation>()
        for ((id, current) in existing) {
            if (id in alerts && missing.remove(current)) continue
            operations.add(ContentProviderOperation.newDelete(Events.CONTENT_URI)
                .withSelection("$owned AND ${Events._ID}=?", args + id.toString()).withExpectedCount(1).build())
        }
        for (item in missing) {
            val values = ContentValues().apply {
                put(Events.CALENDAR_ID, item.calendar)
                put(Events.CUSTOM_APP_PACKAGE, packageName)
                put(Events.CUSTOM_APP_URI, item.key)
                put(Events.TITLE, item.title)
                put(Events.DTSTART, item.start)
                put(Events.EVENT_TIMEZONE, item.zone)
                put(Events.HAS_ALARM, 1)
                put(Events.AVAILABILITY, Events.AVAILABILITY_FREE)
                if (item.recurrence == null) put(Events.DTEND, item.start + 60_000L)
                else {
                    put(Events.DURATION, "PT1M")
                    put(Events.RRULE, item.recurrence)
                    item.exclusions?.let { put(Events.EXDATE, it) }
                }
            }
            val index = operations.size
            operations.add(ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(values).build())
            operations.add(ContentProviderOperation.newInsert(Reminders.CONTENT_URI)
                .withValueBackReference(Reminders.EVENT_ID, index)
                .withValue(Reminders.MINUTES, 0)
                .withValue(Reminders.METHOD, Reminders.METHOD_ALERT).build())
        }
        if (operations.isEmpty()) return
        resolver.applyBatch(CalendarContract.AUTHORITY, operations)
        val saved = events()
        check(saved.values.toSet() == desired && alerted(saved.keys) == saved.keys)
    }

    private companion object {
        val utcDate: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT)
            .withZone(ZoneOffset.UTC)
    }
}
