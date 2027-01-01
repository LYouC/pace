package com.pace.app.feature.task.reminder

import android.app.PendingIntent
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import com.pace.app.PaceApplication
import com.pace.app.ReminderReceiver
import com.pace.app.feature.task.domain.DetailAction
import com.pace.app.feature.task.domain.Reminder
import com.pace.app.feature.task.domain.ReminderOccurrence
import com.pace.app.feature.task.domain.TaskEdit
import com.pace.app.feature.task.domain.TaskResult
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReminderNotificationTest {
    @Test fun registrationRescheduleCompletionAndRemoval() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PaceApplication
        val workspace = app.workspace
        val id = UUID.randomUUID().toString()
        val first = app.calendar.now().toLocalDateTime().withSecond(0).withNano(0).plusHours(1)
        fun item(minutes: Long) = ReminderOccurrence(id, id, first.plusMinutes(minutes))
        fun exists(item: ReminderOccurrence): Boolean = PendingIntent.getBroadcast(
            app, 0, Intent(app, ReminderReceiver::class.java).setData(item.uri()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        ) != null
        suspend fun task() = workspace.read(app.calendar.today()).tree[id]!!
        val rule = Reminder(id, first.toLocalDate(), first.toLocalTime())
        val edit = TaskEdit(null, "核对清单", "", null, null, null, emptyList(), newTaskId = id, reminders = listOf(rule))
        assertEquals(TaskResult.Saved, workspace.editTask(edit))
        try {
            app.reminderNotifications.sync()
            assertTrue(exists(item(0)))
            val next = item(5).at
            val changed = rule.copy(date = next.toLocalDate(), time = next.toLocalTime())
            workspace.editTask(edit.copy(task = task().reference, reminders = listOf(changed)))
            app.reminderNotifications.sync()
            assertFalse(exists(item(0)))
            assertTrue(exists(item(5)))
            for (done in listOf(true, false)) {
                workspace.setTaskCompleted(task().reference, done)
                app.reminderNotifications.sync()
                assertEquals(!done, exists(item(5)))
            }
            workspace.editTask(edit.copy(task = task().reference, reminders = emptyList()))
            app.reminderNotifications.sync()
            assertFalse(exists(item(5)))
        } finally {
            workspace.applyDetailAction(task().reference, DetailAction.Delete, app.calendar.today(), null, emptyList())
        }
    }
}
