package com.pace.app.ui

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pace.app.BuildConfig
import com.pace.app.GitHubUnavailable
import com.pace.app.GitHubUpdates
import com.pace.app.UpdateRelease
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Available(val release: UpdateRelease) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data class Failed(val message: String, val release: UpdateRelease?) : UpdateState
    data class Ready(val apk: File, val release: UpdateRelease) : UpdateState
    data class Permission(val pending: Ready) : UpdateState
    data object InstallerUnavailable : UpdateState
}

internal class AppUpdateViewModel(
    private val app: Application,
    private val saved: SavedStateHandle,
    private val updates: GitHubUpdates = GitHubUpdates(),
) : ViewModel() {
    private val current = MutableStateFlow<UpdateState>(
        saved.get<Bundle>("pending")?.let {
            val file = app.cacheDir.resolve("updates").resolve(requireNotNull(it.getString("file")))
            val release = UpdateRelease(requireNotNull(it.getString("version")), it.getLong("size"))
            UpdateState.Ready(file, release)
        } ?: UpdateState.Idle,
    )
    val state = current.asStateFlow()
    private var job: Job? = null

    fun check() {
        if (job?.isActive == true) return
        current.value = UpdateState.Checking
        job = viewModelScope.launch {
            current.value = try {
                updates.check()?.let { UpdateState.Available(it) } ?: UpdateState.Current
            } catch (e: IOException) {
                ensureActive()
                failure(e, null)
            }
        }
    }

    fun download(release: UpdateRelease) {
        if (job?.isActive == true) return
        var last = UpdateState.Downloading(0)
        current.value = last
        job = viewModelScope.launch {
            var temp: File? = null
            try {
                val apk = withContext(Dispatchers.IO) {
                    val dir = app.cacheDir.resolve("updates")
                    dir.mkdirs()
                    // Remove cached installers left by a previous update or interrupted process.
                    dir.listFiles()?.forEach { it.delete() }
                    val file = File.createTempFile("pace-", ".apk", dir)
                    temp = file
                    updates.download(release, file) { percent ->
                        ensureActive()
                        if (percent != last.percent) {
                            val next = UpdateState.Downloading(percent)
                            current.compareAndSet(last, next)
                            last = next
                        }
                    }
                    ensureActive()
                    if (!app.isUpdate(file, release)) throw InvalidApk()
                    file
                }
                current.value = UpdateState.Ready(apk, release)
                temp = null
            } catch (e: IOException) {
                ensureActive()
                current.value = failure(e, release)
            } finally {
                temp?.delete()
            }
        }
    }

    private fun failure(error: IOException, release: UpdateRelease?): UpdateState.Failed {
        val message = when {
            error is GitHubUnavailable -> "当前网络可能无法访问 GitHub，请切换网络后重试。"
            error is InvalidApk -> "安装包与当前应用不匹配，无法覆盖安装。"
            release != null -> "下载失败，请稍后重试。"
            else -> "检查更新失败，请稍后重试。"
        }
        return UpdateState.Failed(message, release)
    }

    fun requirePermission(pending: UpdateState.Ready) {
        saved["pending"] = bundleOf(
            "file" to pending.apk.name, "version" to pending.release.version, "size" to pending.release.size,
        )
        current.value = UpdateState.Permission(pending)
    }

    fun permissionResult() {
        val waiting = current.value as? UpdateState.Permission ?: return
        if (app.packageManager.canRequestPackageInstalls()) current.value = waiting.pending
    }

    fun missingApk(release: UpdateRelease) {
        saved.remove<Bundle>("pending")
        current.value = UpdateState.Failed("安装包已被清理，请重新下载。", release)
    }

    fun installFailed() {
        saved.remove<Bundle>("pending")
        current.value = UpdateState.InstallerUnavailable
    }

    fun dismiss() {
        job?.cancel()
        saved.remove<Bundle>("pending")
        current.value = UpdateState.Idle
    }
}

private class InvalidApk : IOException()

internal fun Context.isUpdate(file: File, release: UpdateRelease): Boolean {
    val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
    val archive = packageManager.getPackageArchiveInfo(file.path, flags) ?: return false
    if (archive.packageName != packageName || archive.versionName != release.version ||
        archive.longVersionCode <= BuildConfig.VERSION_CODE) return false
    val installed = packageManager.getPackageInfo(packageName, flags).signingInfo ?: return false
    val signers = archive.signingInfo?.apkContentsSigners ?: return false
    return signers.isNotEmpty() && signers.toSet() == installed.apkContentsSigners.toSet()
}
