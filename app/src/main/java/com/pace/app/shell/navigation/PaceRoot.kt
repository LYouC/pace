package com.pace.app.shell.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pace.app.PaceApplication
import com.pace.app.core.designsystem.PaceTheme
import com.pace.app.feature.diary.DiaryScreen
import com.pace.app.feature.diary.DiaryViewModel
import com.pace.app.feature.ledger.LedgerScreen
import com.pace.app.feature.ledger.LedgerViewModel
import com.pace.app.feature.task.ui.LocalTaskReminders
import com.pace.app.feature.task.ui.TodayViewModel
import com.pace.app.feature.task.ui.WorkspaceScreen
import com.pace.app.shell.entrance.HiddenScene
import com.pace.app.shell.entrance.AboutPage
import com.pace.app.shell.settings.ModelSettingsPage
import com.pace.app.shell.settings.SettingsPage
import com.pace.app.shell.settings.ThemeSelector

@Composable
internal fun PaceRoot(
    pace: PaceApplication, launch: LaunchState,
    onDarkChange: (Boolean) -> Unit, protectContent: (Boolean) -> Unit,
) {
    val theme by pace.preferences.theme.collectAsStateWithLifecycle()
    PaceTheme(theme, onDarkChange) {
        Box {
            val destination = launch.destination
            if (destination == Destination.Workspace) {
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
            if (destination == Destination.About) {
                AboutPage(pace.calendar.today(), onBack = { launch.destination = Destination.Scene }) {
                    launch.destination = Destination.Diary
                }
            }
            if (destination == Destination.Diary) {
                val diary = viewModel<DiaryViewModel> {
                    DiaryViewModel(pace.diary, pace.calendar, pace.modelSettings)
                }
                DisposableEffect(diary) {
                    protectContent(true)
                    onDispose {
                        diary.leave()
                        protectContent(false)
                    }
                }
                CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                    DiaryScreen(diary, pace.deviceTimeChanges) { launch.destination = Destination.About }
                }
            }
            if (destination == Destination.Ledger) {
                val model = viewModel { LedgerViewModel(pace.ledger, pace.calendar, pace.modelSettings) }
                var settings by rememberSaveable { mutableStateOf(false) }
                LedgerScreen(model, pace.deviceTimeChanges,
                    themeSelector = { ThemeSelector(theme, pace.preferences::setTheme) },
                    onModelSettings = { settings = true },
                    onExit = { launch.destination = Destination.Scene })
                if (settings) ModelSettingsPage(pace.modelSettings) { settings = false }
            }
            AnimatedVisibility(destination == Destination.Scene, enter = fadeIn(tween(180)), exit = fadeOut(tween(420))) {
                HiddenScene(onAbout = {
                    if (launch.destination == Destination.Scene) launch.destination = Destination.About
                }, onLedger = {
                    if (launch.destination == Destination.Scene) launch.destination = Destination.Ledger
                }) {
                    if (launch.destination == Destination.Scene) launch.destination = Destination.Workspace
                }
            }
        }
    }
}
