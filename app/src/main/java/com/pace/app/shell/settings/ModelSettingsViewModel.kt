package com.pace.app.shell.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pace.app.core.model.InvalidModelSettings
import com.pace.app.core.model.KoogModelTransport
import com.pace.app.core.model.ModelFailure
import com.pace.app.core.model.ModelSettings
import com.pace.app.core.model.ModelSettingsStore
import com.pace.app.core.model.ModelTestResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface ModelSettingsWrite {
    data object Idle : ModelSettingsWrite
    data object InProgress : ModelSettingsWrite
    data class Receipt(val message: String, val savedSettings: ModelSettings?) : ModelSettingsWrite
}

internal sealed interface ModelConnectionTest {
    data object Idle : ModelConnectionTest
    data object Running : ModelConnectionTest
    data class Success(val result: ModelTestResult) : ModelConnectionTest
    data class Failure(val message: String) : ModelConnectionTest
}

internal class ModelSettingsViewModel(
    private val store: ModelSettingsStore,
    private val transport: KoogModelTransport = KoogModelTransport(),
) : ViewModel() {
    private val currentWrite = MutableStateFlow<ModelSettingsWrite>(ModelSettingsWrite.Idle)
    val write = currentWrite.asStateFlow()
    private val currentTest = MutableStateFlow<ModelConnectionTest>(ModelConnectionTest.Idle)
    val connectionTest = currentTest.asStateFlow()
    private var testJob: Job? = null

    fun save(address: String, model: String, key: String, reasoningEffort: String) = submit {
        val error = store.save(address, model, key, reasoningEffort)
        if (error == null) {
            ModelSettingsWrite.Receipt("已保存到本机", store.settings.value)
        } else {
            ModelSettingsWrite.Receipt(error, savedSettings = null)
        }
    }

    fun clear() = submit {
        resetTest()
        if (store.clear()) {
            ModelSettingsWrite.Receipt("已清除模型设置", store.settings.value)
        } else {
            ModelSettingsWrite.Receipt("本机保存失败，请重试", savedSettings = null)
        }
    }

    fun test(address: String, model: String, key: String, reasoningEffort: String) {
        if (currentWrite.value != ModelSettingsWrite.Idle || currentTest.value == ModelConnectionTest.Running) return
        currentTest.value = ModelConnectionTest.Running
        testJob = viewModelScope.launch {
            currentTest.value = try {
                val credentials = store.draftCredentials(address, model, key, reasoningEffort)
                ModelConnectionTest.Success(transport.test(credentials))
            } catch (failure: InvalidModelSettings) {
                ModelConnectionTest.Failure(failure.message.orEmpty())
            } catch (failure: ModelFailure) {
                ModelConnectionTest.Failure(failure.message.orEmpty())
            } catch (_: TimeoutCancellationException) {
                ModelConnectionTest.Failure("连接测试超时，请重试")
            }
        }
    }

    fun resetTest() {
        testJob?.cancel()
        testJob = null
        currentTest.value = ModelConnectionTest.Idle
    }

    fun acknowledge(receipt: ModelSettingsWrite.Receipt) {
        if (currentWrite.value === receipt) currentWrite.value = ModelSettingsWrite.Idle
    }

    private fun submit(operation: suspend () -> ModelSettingsWrite.Receipt) {
        if (currentWrite.value != ModelSettingsWrite.Idle || currentTest.value == ModelConnectionTest.Running) return
        currentWrite.value = ModelSettingsWrite.InProgress
        viewModelScope.launch {
            currentWrite.value = operation()
        }
    }
}
