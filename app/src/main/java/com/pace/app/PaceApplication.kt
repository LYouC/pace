package com.pace.app

import android.app.Application
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.room.Room
import com.pace.app.agent.AgentCoordinator
import com.pace.app.agent.FakeModelTransport
import com.pace.app.data.AdjustmentGroupsMigration
import com.pace.app.data.ParentArrangementsMigration
import com.pace.app.data.PaceDatabase
import com.pace.app.data.ModelSettingsStore
import com.pace.app.data.RoomChatStore
import com.pace.app.data.RoomWorkspace
import com.pace.app.data.ThemeMode
import com.pace.app.data.WorkbenchPreferences
import com.pace.app.domain.Workspace
import com.pace.app.domain.WorkspaceCalendar
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class PaceApplication : Application() {
    @Volatile
    private var announcedZone: ZoneId? = null
    private val timeChange = MutableStateFlow(0L)
    internal val deviceTimeChanges = timeChange.asStateFlow()
    private val database by lazy {
        Room.databaseBuilder(this, PaceDatabase::class.java, "pace.db")
            .addMigrations(AdjustmentGroupsMigration, ParentArrangementsMigration).build()
    }
    internal val calendar by lazy { WorkspaceCalendar(Clock.systemUTC()) { announcedZone ?: ZoneId.systemDefault() } }
    internal val workspace by lazy {
        Workspace(RoomWorkspace(database, CoroutineScope(SupervisorJob() + Dispatchers.IO)), calendar::today)
    }
    internal val workbench by lazy {
        WorkbenchPreferences(getSharedPreferences("workbench", MODE_PRIVATE), ::applyTheme)
    }
    internal val agent by lazy {
        AgentCoordinator(
            RoomChatStore(database), workspace, calendar, workbench, FakeModelTransport(fragmentDelayMillis = 350),
            modelSettings, BuildConfig.DEBUG,
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            captureModelRequests = BuildConfig.DEBUG,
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
        applyTheme(workbench.theme.value)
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
