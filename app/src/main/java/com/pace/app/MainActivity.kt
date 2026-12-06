package com.pace.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pace.app.ui.TodayViewModel
import com.pace.app.ui.WorkspaceScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val pace = application as PaceApplication
        val todayFactory = viewModelFactory {
            initializer { TodayViewModel(pace.workspace, pace.calendar) }
        }
        setContent {
            WorkspaceScreen(
                viewModel(factory = todayFactory), pace.workbench, pace.agent, pace.modelSettings, pace.deviceTimeChanges,
            ) { dark ->
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }
}
