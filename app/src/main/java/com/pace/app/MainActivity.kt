package com.pace.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pace.app.shell.navigation.LaunchState
import com.pace.app.shell.navigation.Destination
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

    override fun onPause() {
        if (launchState.destination == Destination.Diary) launchState.destination = Destination.Scene
        super.onPause()
    }

    private fun protectContent(privatePage: Boolean) {
        if (privatePage) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setRecentsScreenshotEnabled(false)
        } else {
            // Keep the last private frame protected until its replacement has been drawn.
            window.decorView.doOnPreDraw { view ->
                view.post {
                    if (launchState.destination != Destination.Diary) {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        setRecentsScreenshotEnabled(true)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) launchState.openReminder(intent)

        val pace = application as PaceApplication
        setContent { PaceRoot(pace, launchState, ::setBarTheme, ::protectContent) }
    }

    private fun setBarTheme(dark: Boolean) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}
