package com.pace.app

import android.app.Application
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.room.Room
import com.pace.app.core.model.ModelSettingsStore
import com.pace.app.core.preferences.AppPreferences
import com.pace.app.core.preferences.ThemeMode
import com.pace.app.core.time.DeviceCalendar
import com.pace.app.feature.diary.DiaryDatabase
import com.pace.app.feature.ledger.LedgerDatabase
import com.pace.app.feature.task.agent.AgentCoordinator
import com.pace.app.feature.task.agent.FakeModelTransport
import com.pace.app.feature.task.data.PaceDatabase
import com.pace.app.feature.task.data.ReminderMigration
import com.pace.app.feature.task.data.RoomChatStore
import com.pace.app.feature.task.data.RoomWorkspace
import com.pace.app.feature.task.data.WorkbenchPreferences
import com.pace.app.feature.task.domain.Workspace
import com.pace.app.feature.task.reminder.ReminderNotifications
import com.pace.app.feature.task.reminder.notificationsAllowed
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class PaceApplication : Application() {
    @Volatile
    private var announcedZone: ZoneId? = null
    private val timeChange = MutableStateFlow(0L)
    internal val deviceTimeChanges = timeChange.asStateFlow()
    private val database by lazy {
        Room.databaseBuilder(this, PaceDatabase::class.java, "workspace.db").addMigrations(ReminderMigration).build()
    }
    internal val calendar by lazy { DeviceCalendar(Clock.systemUTC()) { announcedZone ?: ZoneId.systemDefault() } }
    internal val diary by lazy {
        Room.databaseBuilder(this, DiaryDatabase::class.java, "diary.db").build().diary()
    }
    internal val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val ledger by lazy {
        Room.databaseBuilder(this, LedgerDatabase::class.java, "ledger.db").build()
    }
    private val storage by lazy { RoomWorkspace(database, background) }
    internal val reminderNotifications by lazy {
        ReminderNotifications(this, workspace, calendar, background, startedAt, workbench::consumeNotificationPrompt)
    }
    private val startedAt = java.time.LocalDateTime.now()
    internal val workspace by lazy {
        Workspace(storage, calendar::today) { calendar.now().toLocalDateTime() }
    }
    private val settingsFile by lazy { getSharedPreferences("workbench", MODE_PRIVATE) }
    internal val preferences by lazy { AppPreferences(settingsFile, ::applyTheme) }
    internal val workbench by lazy { WorkbenchPreferences(settingsFile) }
    internal val agent by lazy {
        AgentCoordinator(
            RoomChatStore(database), workspace, calendar, workbench, FakeModelTransport(fragmentDelayMillis = 350),
            modelSettings, BuildConfig.DEBUG,
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            captureModelRequests = BuildConfig.DEBUG,
            notificationsAllowed = { notificationsAllowed() },
        )
    }
    internal val modelSettings by lazy { ModelSettingsStore(getSharedPreferences("models", MODE_PRIVATE)) }

    override fun onCreate() {
        super.onCreate()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) {
                    // Use the system's announced zone even when the process default still has the previous one.
                    announcedZone = intent.getStringExtra(Intent.EXTRA_TIMEZONE)?.let { id ->
                        runCatching { ZoneId.of(id) }.getOrNull()
                    }
                }
                timeChange.value++
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        background.launch {
            combine(storage.snapshot, deviceTimeChanges) { snapshot, _ -> snapshot }.collect { snapshot ->
                if (snapshot.loaded && !snapshot.loadFailed) reminderNotifications.sync()
            }
        }
        applyTheme(preferences.theme.value)
    }

    private fun applyTheme(mode: ThemeMode) {
        getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (mode) {
                ThemeMode.System -> UiModeManager.MODE_NIGHT_AUTO
                ThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }
}
