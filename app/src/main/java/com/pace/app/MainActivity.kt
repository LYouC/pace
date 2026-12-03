package com.pace.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pace.app.ui.TodayViewModel
import com.pace.app.ui.WorkspaceScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as PaceApplication).container
        val todayFactory = viewModelFactory {
            initializer { TodayViewModel(container.workspace, container.calendar) }
        }
        setContent {
            WorkspaceScreen(viewModel(factory = todayFactory))
        }
    }
}
