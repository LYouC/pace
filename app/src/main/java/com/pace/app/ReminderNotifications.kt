package com.pace.app

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.pace.app.domain.ReminderOccurrence
import com.pace.app.domain.WorkspaceView
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val Channel = "task_reminders"
internal const val ReminderTask = "com.pace.app.reminder.task"

internal fun Context.notificationsAllowed(): Boolean {
    val manager = getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(Channel)?.importance != NotificationManager.IMPORTANCE_NONE
}

internal fun ReminderOccurrence.uri(): Uri = Uri.Builder().scheme("pace").authority("reminder")
    .appendPath(taskId).appendPath(reminderId).appendPath(at.toString()).build()

internal class ReminderNotifications(private val app: PaceApplication) {
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val lock = Mutex()
    private val registered = mutableMapOf<ReminderOccurrence, Long>()
    private val calendar = CalendarDelivery(app)
    val calendarStatus = calendar.status
    private var lastSync = app.startedAt

    suspend fun calendars() = withContext(Dispatchers.IO) { calendar.choices() }

    suspend fun selectCalendar(target: ReminderCalendar?) = withContext(Dispatchers.IO) {
        lock.withLock {
            calendar.select(target)
            synchronize(null)
        }
    }

    init {
        notifications.createNotificationChannel(NotificationChannel(Channel, "任务提醒", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun alarm(item: ReminderOccurrence) = PendingIntent.getBroadcast(
        app, 0, Intent(app, ReminderReceiver::class.java).setData(item.uri()), PendingIntent.FLAG_IMMUTABLE,
    )

    // Only observe committed workspace changes. Re-read under the same lock used by alarm delivery.
    suspend fun sync(fired: ReminderOccurrence? = null) = withContext(Dispatchers.IO) {
        lock.withLock { synchronize(fired) }
    }

    private suspend fun synchronize(fired: ReminderOccurrence?) {
        if (fired != null) app.workspace.settleReminders()
        val moment = app.calendar.now()
        val view = app.workspace.read(moment.toLocalDate())
        // A write can commit just before the minute changes. Its first read may already be late.
        val crossed = view.firstRegistrationDue(lastSync, registered.keys)
        for (item in crossed) {
            if (item != fired) view.tree[item.taskId]?.let { post(item, it.title) }
        }
        if (fired != null) {
            registered.remove(fired)
            if (fired.at <= view.now && fired in view.reminderHistory && view.reminders.allows(fired)) {
                view.tree[fired.taskId]?.let { post(fired, it.title) }
            }
        }
        schedule(view, moment.zone)
        lastSync = view.now
        // Calendar providers can accept alerts even when their notification app is disabled.
        // Keep the local path independent and never wait on a provider before posting.
        calendar.sync(view, moment.zone)
    }

    private fun schedule(view: WorkspaceView, zone: ZoneId) {
        val future = view.reminders.upcoming().associateWith { it.at.atZone(zone).toInstant().toEpochMilli() }
        for (item in registered.keys.toList()) {
            // An ordinary alarm may still be waiting for Android after the scheduled minute.
            if (item in future || (item.at <= view.now && view.reminders.allows(item))) continue
            val pending = alarm(item)
            alarms.cancel(pending)
            pending.cancel()
            registered.remove(item)
        }
        for ((item, time) in future) {
            if (registered[item] == time) continue
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm(item))
            registered[item] = time
        }
    }

    private fun post(item: ReminderOccurrence, title: String) {
        if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
            !app.notificationsAllowed()) return
        val open = Intent(app, MainActivity::class.java).setData(item.uri()).putExtra(ReminderTask, item.taskId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val notification = Notification.Builder(app, Channel)
            .setSmallIcon(R.drawable.ic_task_reminder)
            .setContentTitle(title)
            .setContentText("任务提醒 · ${item.at.toLocalTime()}")
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .build()
        notifications.notify(item.uri().toString(), 1, notification)
    }
}

internal fun WorkspaceView.firstRegistrationDue(
    previous: LocalDateTime,
    scheduled: Set<ReminderOccurrence>,
): List<ReminderOccurrence> {
    if (previous.withSecond(0).withNano(0) == now.withSecond(0).withNano(0)) return emptyList()
    return reminderHistory.filter {
        it.at > previous && it.at <= now && it.at >= now.minusMinutes(1) && it !in scheduled && reminders.allows(it)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val parts = intent.data?.pathSegments?.takeIf { it.size == 3 } ?: return
        val item = ReminderOccurrence(parts[0], parts[1], LocalDateTime.parse(parts[2]))
        val result = goAsync()
        val app = context.applicationContext as PaceApplication
        app.background.launch {
            try {
                app.reminderNotifications.sync(item)
            } finally {
                result.finish()
            }
        }
    }
}
