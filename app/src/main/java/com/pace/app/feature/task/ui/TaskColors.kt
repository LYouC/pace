package com.pace.app.feature.task.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.pace.app.core.designsystem.LocalDarkTheme
import com.pace.app.feature.task.domain.Importance

private data class ImportanceColors(val critical: Color, val high: Color, val normal: Color, val optional: Color)

private val lightImportanceColors = ImportanceColors(
    critical = Color(0xFF89463A), high = Color(0xFF795719),
    normal = Color(0xFF426047), optional = Color(0xFF625B81),
)
private val darkImportanceColors = ImportanceColors(
    critical = Color(0xFFEFAB9E), high = Color(0xFFE6C176),
    normal = Color(0xFFA5C3A2), optional = Color(0xFFC8BCE5),
)

private val importanceColors: ImportanceColors
    @Composable get() = if (LocalDarkTheme.current) darkImportanceColors else lightImportanceColors

internal val carriedArrangementColor: Color
    @Composable get() = importanceColors.high

@Composable
internal fun Importance.labelColor(): Color {
    val colors = importanceColors
    return when (this) {
        Importance.Critical -> colors.critical
        Importance.High -> colors.high
        Importance.Normal -> colors.normal
        Importance.Optional -> colors.optional
    }
}
