package com.pace.app.core.preferences

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class ThemeMode { System, Light, Dark }

internal class AppPreferences(
    private val storage: SharedPreferences,
    private val applyTheme: (ThemeMode) -> Unit,
) {
    private val _theme = MutableStateFlow(
        ThemeMode.entries.find { it.name == storage.getString("theme", null) } ?: ThemeMode.System,
    )
    val theme = _theme.asStateFlow()

    private val _hiddenScene = MutableStateFlow(storage.getBoolean("hiddenScene", false))
    val hiddenScene = _hiddenScene.asStateFlow()

    fun setHiddenScene(enabled: Boolean) {
        storage.edit { putBoolean("hiddenScene", enabled) }
        _hiddenScene.value = enabled
    }

    fun setTheme(mode: ThemeMode) {
        if (_theme.value == mode) return
        storage.edit { putString("theme", mode.name) }
        _theme.value = mode
        applyTheme(mode)
    }
}
