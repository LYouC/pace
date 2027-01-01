package com.pace.app.feature.task.reminder

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.pace.app.feature.task.domain.WorkspaceView
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class CalendarStatus(val calendar: ReminderCalendar?, val error: String? = null, val pending: Boolean = false) {
    val hasActiveCalendar: Boolean get() = calendar != null && error == null
}

/** Called on the reminder IO dispatcher under the same lock as AlarmManager scheduling. */
internal class CalendarDelivery(private val context: Context) {
    private val prefs = context.getSharedPreferences("reminder_calendar", Context.MODE_PRIVATE)
    private val owner = prefs.getString("owner", null) ?: UUID.randomUUID().toString().also {
        prefs.edit { putString("owner", it) }
    }
    private val store = CalendarStore(context, owner)
    private val state = MutableStateFlow(CalendarStatus(
        if (!prefs.contains("id")) null else ReminderCalendar(
            prefs.getLong("id", -1), prefs.getString("account", "").orEmpty(),
            prefs.getString("type", "").orEmpty(), prefs.getString("name", "").orEmpty(),
        ),
    ))
    val status = state.asStateFlow()

    fun choices() = store.calendars()

    fun select(calendar: ReminderCalendar?) {
        prefs.edit(commit = true) {
            if (calendar == null) {
                remove("id")
                remove("account")
                remove("type")
                remove("name")
                putBoolean("cleanup", true)
            } else {
                putLong("id", calendar.id)
                putString("account", calendar.account)
                putString("type", calendar.type)
                putString("name", calendar.name)
                remove("cleanup")
            }
        }
        state.value = CalendarStatus(calendar, pending = true)
    }

    fun sync(view: WorkspaceView, zone: ZoneId) {
        val target = state.value.calendar
        if (target == null && !prefs.getBoolean("cleanup", false)) return
        fun failed(message: String) {
            state.value = CalendarStatus(target, message)
        }
        if (!context.hasCalendarAccess()) return failed("需要日历权限才能更新或清理日程")
        try {
            val calendar = if (target == null) null else store.calendars().find {
                it.id == target.id && it.account == target.account && it.type == target.type
            } ?: return failed("所选日历不可用，请重新选择")
            store.reconcile(calendar, if (calendar == null) emptyList() else view.calendarReminders(), zone)
            if (target == null) prefs.edit { remove("cleanup") }
            state.value = CalendarStatus(calendar)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("PaceReminders", "Calendar sync failed: ${e.javaClass.simpleName}")
            failed("日历更新失败，请检查日历后重试")
        }
    }
}
