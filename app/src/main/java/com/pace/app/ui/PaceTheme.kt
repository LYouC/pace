package com.pace.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.pace.app.data.ThemeMode
import com.pace.app.domain.Importance

private val lightColors = lightColorScheme(
    background = Color(0xFFF9F6EF),
    onBackground = Color(0xFF233029),
    surface = Color(0xFFFFFCF6),
    onSurface = Color(0xFF233029),
    surfaceContainer = Color(0xFFECEFE5),
    surfaceContainerLow = Color(0xFFF8F9F4),
    surfaceContainerHigh = Color(0xFFEEF1E7),
    surfaceVariant = Color(0xFFF1F5EA),
    onSurfaceVariant = Color(0xFF5D6A59),
    primary = Color(0xFF3D5A2B),
    onPrimary = Color(0xFFFFFEFA),
    primaryContainer = Color(0xFFE1EAD7),
    onPrimaryContainer = Color(0xFF3F612F),
    secondaryContainer = Color(0xFFE1EAD7),
    onSecondaryContainer = Color(0xFF233029),
    secondary = Color(0xFF5D6A59),
    onSecondary = Color(0xFFFFFEFA),
    outline = Color(0xFF6A765F),
    outlineVariant = Color(0xFFDCDED3),
    error = Color(0xFF904B3F),
)

private val darkColors = darkColorScheme(
    background = Color(0xFF191F1A),
    onBackground = Color(0xFFEBEFE4),
    surface = Color(0xFF222B23),
    onSurface = Color(0xFFEBEFE4),
    surfaceContainer = Color(0xFF202920),
    surfaceContainerLow = Color(0xFF1B221D),
    surfaceContainerHigh = Color(0xFF283323),
    surfaceVariant = Color(0xFF283323),
    onSurfaceVariant = Color(0xFFBAC6AF),
    primary = Color(0xFFB7CE9E),
    onPrimary = Color(0xFF192115),
    primaryContainer = Color(0xFF303F2E),
    onPrimaryContainer = Color(0xFFBED7A8),
    secondaryContainer = Color(0xFF303F2E),
    onSecondaryContainer = Color(0xFFEBEFE4),
    secondary = Color(0xFFBAC6AF),
    onSecondary = Color(0xFF192115),
    outline = Color(0xFF8FA379),
    outlineVariant = Color(0xFF3C483A),
    error = Color(0xFFE3A193),
)

private data class ImportanceColors(val critical: Color, val high: Color, val normal: Color, val optional: Color)

private val lightImportanceColors = ImportanceColors(
    critical = Color(0xFF89463A), high = Color(0xFF795719),
    normal = Color(0xFF426047), optional = Color(0xFF625B81),
)
private val darkImportanceColors = ImportanceColors(
    critical = Color(0xFFEFAB9E), high = Color(0xFFE6C176),
    normal = Color(0xFFA5C3A2), optional = Color(0xFFC8BCE5),
)
private val LocalImportanceColors = staticCompositionLocalOf { lightImportanceColors }
private val LocalFocusOutline = staticCompositionLocalOf { Color(0xFFA7BA96) }

internal val focusOutline: Color
    @Composable get() = LocalFocusOutline.current

internal val carriedArrangementColor: Color
    @Composable get() = LocalImportanceColors.current.high

@Composable
internal fun Importance.labelColor(): Color {
    val colors = LocalImportanceColors.current
    return when (this) {
        Importance.Critical -> colors.critical
        Importance.High -> colors.high
        Importance.Normal -> colors.normal
        Importance.Optional -> colors.optional
    }
}

@Composable
internal fun PaceTheme(
    mode: ThemeMode,
    onDarkChange: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    SideEffect { onDarkChange(dark) }
    CompositionLocalProvider(
        LocalImportanceColors provides if (dark) darkImportanceColors else lightImportanceColors,
        LocalFocusOutline provides if (dark) Color(0xFF637C59) else Color(0xFFA7BA96),
    ) {
        MaterialTheme(colorScheme = if (dark) darkColors else lightColors, content = content)
    }
}
