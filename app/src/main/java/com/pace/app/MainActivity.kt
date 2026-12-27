package com.pace.app

import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pace.app.ui.TodayViewModel
import com.pace.app.ui.WorkspaceScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val notificationTarget = mutableStateOf<String?>(null)

    override fun onResume() {
        super.onResume()
        val app = application as PaceApplication
        app.background.launch { app.reminderNotifications.sync() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        notificationTarget.value = intent.getStringExtra(ReminderTask)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) notificationTarget.value = intent.getStringExtra(ReminderTask)

        val pace = application as PaceApplication
        val todayFactory = viewModelFactory {
            initializer { TodayViewModel(pace.workspace, pace.calendar) { pace.reminderNotifications.sync() } }
        }
        setContent {
            WorkspaceScreen(
                viewModel(factory = todayFactory), pace.workbench, pace.agent, pace.modelSettings, pace.deviceTimeChanges,
                notificationTarget.value, { notificationTarget.value = null },
            ) { dark ->
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }
}
