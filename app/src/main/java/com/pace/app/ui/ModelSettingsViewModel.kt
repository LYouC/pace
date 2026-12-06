package com.pace.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pace.app.data.ModelSettings
import com.pace.app.data.ModelSettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface ModelSettingsWrite {
    data object Idle : ModelSettingsWrite
    data object InProgress : ModelSettingsWrite
    data class Receipt(val message: String, val savedSettings: ModelSettings?) : ModelSettingsWrite
}

internal class ModelSettingsViewModel(private val store: ModelSettingsStore) : ViewModel() {
    private val currentWrite = MutableStateFlow<ModelSettingsWrite>(ModelSettingsWrite.Idle)
    val write = currentWrite.asStateFlow()

    fun save(address: String, model: String, key: String) = submit {
        val error = store.save(address, model, key)
        if (error == null) {
            ModelSettingsWrite.Receipt("已保存到本机", store.settings.value)
        } else {
            ModelSettingsWrite.Receipt(error, savedSettings = null)
        }
    }

    fun clear() = submit {
        if (store.clear()) {
            ModelSettingsWrite.Receipt("已清除模型设置", store.settings.value)
        } else {
            ModelSettingsWrite.Receipt("本机保存失败，请重试", savedSettings = null)
        }
    }

    fun acknowledge(receipt: ModelSettingsWrite.Receipt) {
        if (currentWrite.value === receipt) currentWrite.value = ModelSettingsWrite.Idle
    }

    private fun submit(operation: suspend () -> ModelSettingsWrite.Receipt) {
        if (currentWrite.value != ModelSettingsWrite.Idle) return
        currentWrite.value = ModelSettingsWrite.InProgress
        viewModelScope.launch {
            currentWrite.value = operation()
        }
    }
}
