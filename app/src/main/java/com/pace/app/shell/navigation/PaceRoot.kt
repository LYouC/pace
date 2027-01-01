package com.pace.app.shell.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pace.app.PaceApplication
import com.pace.app.core.designsystem.PaceTheme
import com.pace.app.core.designsystem.isDark
import com.pace.app.feature.task.ui.LocalTaskReminders
import com.pace.app.feature.task.ui.TodayViewModel
import com.pace.app.feature.task.ui.WorkspaceScreen
import com.pace.app.shell.entrance.HiddenScene
import com.pace.app.shell.settings.ModelSettingsPage
import com.pace.app.shell.settings.SettingsPage

@Composable
internal fun PaceRoot(pace: PaceApplication, launch: LaunchState, onDarkChange: (Boolean) -> Unit) {
    val theme by pace.preferences.theme.collectAsStateWithLifecycle()
    PaceTheme(theme, onDarkChange) {
        Box {
            if (!launch.covered) {
                val model = viewModel<TodayViewModel> {
                    TodayViewModel(pace.workspace, pace.calendar) { pace.reminderNotifications.sync() }
                }
                var showModelSettings by rememberSaveable { mutableStateOf(false) }
                CompositionLocalProvider(LocalTaskReminders provides pace.reminderNotifications) {
                    WorkspaceScreen(
                        model, pace.workbench, pace.agent, pace.deviceTimeChanges,
                        launch.notificationTarget, { launch.notificationTarget = null },
                        onModelSettings = { showModelSettings = true },
                    ) { modifier, scroll ->
                        val preference by pace.workbench.preference.collectAsStateWithLifecycle()
                        val mode by pace.workbench.agentExecutionMode.collectAsStateWithLifecycle()
                        SettingsPage(
                            theme, preference, pace.preferences::setTheme, pace.workbench::savePreference,
                            mode, pace.workbench::setAgentExecutionMode, modifier, scroll,
                        ) { showModelSettings = true }
                    }
                }
                if (showModelSettings) {
                    ModelSettingsPage(pace.modelSettings) { showModelSettings = false }
                }
            }
            AnimatedVisibility(launch.covered, exit = fadeOut(tween(420))) {
                HiddenScene(theme.isDark()) { launch.covered = false }
            }
        }
    }
}
