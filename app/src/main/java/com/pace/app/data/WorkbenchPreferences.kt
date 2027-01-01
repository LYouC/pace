package com.pace.app.data

import android.content.SharedPreferences
import androidx.core.content.edit
import com.pace.app.agent.AgentExecutionMode
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class ThemeMode { System, Light, Dark }
internal enum class Energy(val label: String) {
    High("精力充足"),
    Steady("状态平稳"),
    Tired("有些疲惫"),
    Recovering("需要恢复"),
}

internal val Energy?.statusLabel: String get() = this?.label ?: "尚未说明"

internal data class ReportedEnergy(val value: Energy, val updatedAt: Instant)

internal class WorkbenchPreferences(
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

    private val _preference = MutableStateFlow(storage.getString("preference", "").orEmpty())
    val preference = _preference.asStateFlow()

    private val _agentExecutionMode = MutableStateFlow(
        AgentExecutionMode.entries.find { it.name == storage.getString("agentExecutionMode", null) }
            ?: AgentExecutionMode.ConfirmEachTime,
    )
    val agentExecutionMode = _agentExecutionMode.asStateFlow()

    private val _energy = MutableStateFlow(
        Energy.entries.find { it.name == storage.getString("energy", null) }?.let {
            ReportedEnergy(it, Instant.ofEpochMilli(storage.getLong("energyTime", 0)))
        },
    )
    val energy = _energy.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        if (_theme.value == mode) return
        storage.edit { putString("theme", mode.name) }
        _theme.value = mode
        applyTheme(mode)
    }

    fun savePreference(value: String) {
        storage.edit { putString("preference", value) }
        _preference.value = value
    }

    fun setAgentExecutionMode(mode: AgentExecutionMode) {
        if (_agentExecutionMode.value == mode) return
        storage.edit { putString("agentExecutionMode", mode.name) }
        _agentExecutionMode.value = mode
    }

    fun reportEnergy(value: Energy?) {
        val entry = value?.let { ReportedEnergy(it, Instant.now()) }
        storage.edit {
            if (entry == null) {
                remove("energy")
                remove("energyTime")
            } else {
                putString("energy", entry.value.name)
                putLong("energyTime", entry.updatedAt.toEpochMilli())
            }
        }
        _energy.value = entry
    }

    fun lastSessionId(): String? = storage.getString("session", null)

    fun rememberSession(id: String) {
        storage.edit { putString("session", id) }
    }
}
