package com.pace.app.core.model

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class ModelSettings(
    val address: String = "",
    val model: String = "",
    val hasKey: Boolean = false,
    val reasoningEffort: String? = null,
)
internal data class ModelCredentials(val settings: ModelSettings, val key: String)
internal class InvalidModelSettings(message: String) : IllegalArgumentException(message)

internal class ModelSettingsStore(private val preferences: SharedPreferences) {
    private val mutex = Mutex()
    private val current = MutableStateFlow(
        ModelSettings(
            preferences.getString("address", "").orEmpty(), preferences.getString("model", "").orEmpty(),
            preferences.contains("ciphertext") && preferences.contains("iv"),
            preferences.getString("reasoning_effort", null),
        ),
    )
    val settings = current.asStateFlow()

    // An omitted effort keeps the saved value. A blank input resets it to the service default.
    suspend fun save(
        address: String,
        model: String,
        apiKey: String,
        reasoningEffort: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val credentials = try {
                resolveCredentials(address, model, apiKey, reasoningEffort)
            } catch (failure: InvalidModelSettings) {
                return@withLock failure.message
            }
            val settings = credentials.settings
            val editor = preferences.edit()
                .putString("address", settings.address)
                .putString("model", settings.model)
                .putString("reasoning_effort", settings.reasoningEffort)
            if (apiKey.isNotBlank()) {
                try {
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.ENCRYPT_MODE, secret(create = true))
                    cipher.updateAAD(settings.address.encodeToByteArray())
                    editor.putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                    editor.putString("ciphertext", Base64.encodeToString(cipher.doFinal(credentials.key.encodeToByteArray()), Base64.NO_WRAP))
                } catch (failure: Exception) {
                    when (failure) {
                        is GeneralSecurityException, is IOException, is ProviderException ->
                            return@withLock "系统无法保护 API Key，请重试"
                        else -> throw failure
                    }
                }
            }
            if (!editor.commit()) return@withLock "本机保存失败，请重试"
            current.value = settings
            null
        }
    }

    suspend fun draftCredentials(
        address: String,
        model: String,
        apiKey: String,
        reasoningEffort: String,
    ): ModelCredentials = withContext(Dispatchers.IO) {
        mutex.withLock { resolveCredentials(address, model, apiKey, reasoningEffort) }
    }

    private fun resolveCredentials(
        address: String,
        model: String,
        apiKey: String,
        reasoningEffort: String?,
    ): ModelCredentials {
        val url = address.trim().toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null
        }?.toString() ?: throw InvalidModelSettings("请输入有效的 HTTPS 地址")
        val modelName = model.trim()
        if (modelName.isEmpty()) throw InvalidModelSettings("请输入模型名称")
        val key = apiKey.trim()
        if (key.any { it < '!' || it > '~' }) throw InvalidModelSettings("请检查 API Key 的字符")
        val previous = current.value
        val effectiveKey = if (key.isNotEmpty()) key else {
            if (!previous.hasKey || url != previous.address) throw InvalidModelSettings("请填写此地址对应的 API Key")
            readSavedKey(url) ?: throw InvalidModelSettings("已保存的 API Key 无法读取，请重新填写")
        }
        val effort = (reasoningEffort ?: previous.reasoningEffort)?.trim()?.takeIf(String::isNotEmpty)
        return ModelCredentials(ModelSettings(url, modelName, hasKey = true, reasoningEffort = effort), effectiveKey)
    }

    suspend fun credentials(): ModelCredentials? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val settings = current.value
            if (!settings.hasKey || settings.address.isBlank() || settings.model.isBlank()) return@withLock null
            readSavedKey(settings.address)?.let { ModelCredentials(settings, it) }
        }
    }

    private fun readSavedKey(address: String): String? {
        return try {
            val iv = preferences.getString("iv", null) ?: return null
            val ciphertext = preferences.getString("ciphertext", null) ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secret(create = false), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            cipher.updateAAD(address.encodeToByteArray())
            cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)).decodeToString().takeIf(String::isNotBlank)
        } catch (failure: Exception) {
            when (failure) {
                is GeneralSecurityException, is IOException, is ProviderException, is IllegalArgumentException,
                is ClassCastException -> null
                else -> throw failure
            }
        }
    }

    suspend fun clear(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!preferences.edit().clear().commit()) return@withLock false
            current.value = ModelSettings()
            true
        }
    }

    private fun secret(create: Boolean): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        if (!create) throw GeneralSecurityException()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "pace-model-api-key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
