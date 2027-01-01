package com.pace.app.shell.update

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.withResumed
import com.pace.app.BuildConfig
import com.pace.app.PaceApplication
import com.pace.app.core.designsystem.DetailIcon
import com.pace.app.core.designsystem.DetailLine

@Composable
internal fun AppUpdateSetting() {
    val app = LocalContext.current.applicationContext as PaceApplication
    val model = viewModel { AppUpdateViewModel(app, createSavedStateHandle()) }
    UpdateControl(model)
}

@Composable
internal fun UpdateControl(model: AppUpdateViewModel) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val state by model.state.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.permissionResult()
    }
    OutlinedCard(
        onClick = {
            focus.clearFocus()
            model.check()
        },
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        DetailLine(Modifier.padding(horizontal = 14.dp)) {
            Text("检查更新", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            DetailIcon(Icons.AutoMirrored.Outlined.KeyboardArrowRight)
        }
    }

    fun launchSystem(action: () -> Unit) {
        try {
            action()
        } catch (_: ActivityNotFoundException) {
            model.installFailed()
        } catch (_: SecurityException) {
            model.installFailed()
        }
    }

    val status = state
    when (status) {
        UpdateState.Idle -> return
        is UpdateState.Ready -> {
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            LaunchedEffect(status) {
                lifecycle.withResumed {
                    if (status.apk.length() != status.release.size) {
                        model.missingApk(status.release)
                    } else if (!context.packageManager.canRequestPackageInstalls()) {
                        model.requirePermission(status)
                    } else {
                        launchSystem {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", status.apk)
                            context.startActivity(Intent(Intent.ACTION_VIEW)
                                .setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                            model.dismiss()
                        }
                    }
                }
            }
            return
        }
        else -> Unit
    }

    AlertDialog(
        onDismissRequest = model::dismiss,
        title = {
            Text(when (status) {
                UpdateState.Checking -> "正在检查更新…"
                UpdateState.Current -> "当前已是最新版本"
                is UpdateState.Available -> "发现新版本 v${status.release.version}"
                is UpdateState.Downloading -> "正在下载更新"
                is UpdateState.Permission -> "允许安装更新"
                UpdateState.InstallerUnavailable -> "无法启动系统安装程序"
                is UpdateState.Failed -> if (status.release == null) "检查更新" else "下载 v${status.release.version}"
            })
        },
        text = {
            when (status) {
                UpdateState.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                is UpdateState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(progress = { status.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("${status.percent}%")
                }
                is UpdateState.Permission -> Text("请在系统设置中允许 pace 安装应用，返回后将继续安装。")
                UpdateState.InstallerUnavailable -> Text("请检查系统安装权限后再试。")
                is UpdateState.Failed -> Text(status.message)
                else -> Text("当前版本 v${BuildConfig.VERSION_NAME}")
            }
        },
        confirmButton = {
            when (status) {
                is UpdateState.Available -> TextButton(onClick = { model.download(status.release) }) { Text("立即更新") }
                is UpdateState.Permission -> TextButton(onClick = {
                    launchSystem {
                        permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            "package:${context.packageName}".toUri()))
                    }
                }) { Text("前往设置") }
                is UpdateState.Failed -> TextButton(onClick = {
                    if (status.release == null) model.check() else model.download(status.release)
                }) { Text("重试") }
                UpdateState.Current, UpdateState.InstallerUnavailable ->
                    TextButton(onClick = model::dismiss) { Text("确定") }
                else -> Unit
            }
        },
        dismissButton = {
            if (status != UpdateState.Current && status != UpdateState.InstallerUnavailable) {
                TextButton(onClick = model::dismiss) {
                    Text(when (status) {
                        is UpdateState.Available -> "暂不更新"
                        is UpdateState.Downloading -> "取消下载"
                        else -> "取消"
                    })
                }
            }
        },
    )
}
