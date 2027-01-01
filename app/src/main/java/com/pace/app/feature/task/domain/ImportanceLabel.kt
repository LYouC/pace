package com.pace.app.feature.task.domain

internal fun Importance?.displayLabel(): String = when (this) {
    Importance.Critical -> "关键"
    Importance.High -> "优先"
    Importance.Normal -> "常规"
    Importance.Optional -> "可选"
    null -> "未设置"
}
