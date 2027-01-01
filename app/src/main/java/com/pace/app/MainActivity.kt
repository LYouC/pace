package com.pace.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pace.app.core.designsystem.PaceTheme
import com.pace.app.core.designsystem.isDark
import com.pace.app.ui.HiddenScene
import com.pace.app.ui.TodayViewModel
import com.pace.app.ui.WorkspaceScreen
import kotlinx.coroutines.launch

// Survives configuration changes only. A restored task after process death starts fresh.
private class LaunchState(enabled: Boolean) : ViewModel() {
    var covered by mutableStateOf(enabled)
    var notificationTarget by mutableStateOf<String?>(null)

    fun openReminder(intent: Intent) {
        val id = intent.getStringExtra(ReminderTask) ?: return
        val uri = intent.data ?: return
        if (uri.scheme != "pace" || uri.authority != "reminder" ||
            uri.pathSegments.size != 3 || uri.pathSegments.first() != id) return
        notificationTarget = id
        covered = false
    }
}

class MainActivity : ComponentActivity() {
    private val launchState by viewModels<LaunchState> {
        viewModelFactory {
            initializer { LaunchState((application as PaceApplication).preferences.hiddenScene.value) }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = application as PaceApplication
        app.background.launch { app.reminderNotifications.sync() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        launchState.openReminder(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) launchState.openReminder(intent)

        val pace = application as PaceApplication
        val todayFactory = viewModelFactory {
            initializer { TodayViewModel(pace.workspace, pace.calendar) { pace.reminderNotifications.sync() } }
        }
        setContent {
            val theme by pace.preferences.theme.collectAsStateWithLifecycle()
            PaceTheme(theme, ::setBarTheme) {
                Box {
                    if (!launchState.covered) {
                        WorkspaceScreen(
                            viewModel(factory = todayFactory), pace.workbench, pace.agent, pace.modelSettings, pace.deviceTimeChanges,
                            launchState.notificationTarget, { launchState.notificationTarget = null }, theme, pace.preferences::setTheme,
                        )
                    }
                    AnimatedVisibility(launchState.covered, exit = fadeOut(tween(420))) {
                        val dark = theme.isDark()
                        HiddenScene(dark) { launchState.covered = false }
                    }
                }
            }
        }
    }

    private fun setBarTheme(dark: Boolean) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}
