package com.pace.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pace.app.shell.navigation.LaunchState
import com.pace.app.shell.navigation.PaceRoot
import kotlinx.coroutines.launch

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
        setContent { PaceRoot(pace, launchState, ::setBarTheme) }
    }

    private fun setBarTheme(dark: Boolean) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}
