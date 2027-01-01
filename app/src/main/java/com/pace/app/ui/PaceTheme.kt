package com.pace.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pace.app.data.ThemeMode
import com.pace.app.domain.Importance

private val lightColors = lightColorScheme(
    background = Color(0xFFF5F6F2),
    onBackground = Color(0xFF1A302B),
    surface = Color(0xFFFFFEFB),
    onSurface = Color(0xFF1A302B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F9F5),
    surfaceContainer = Color(0xFFEBF0EB),
    surfaceContainerHigh = Color(0xFFE6EDE8),
    surfaceContainerHighest = Color(0xFFDCE6E0),
    surfaceVariant = Color(0xFFEBF0EB),
    onSurfaceVariant = Color(0xFF596C65),
    primary = Color(0xFF216952),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9EEE3),
    onPrimaryContainer = Color(0xFF185640),
    secondaryContainer = Color(0xFFE1EEE6),
    onSecondaryContainer = Color(0xFF224737),
    secondary = Color(0xFF52665D),
    onSecondary = Color.White,
    inverseSurface = Color(0xFF203730),
    inverseOnSurface = Color(0xFFECF4EE),
    inversePrimary = Color(0xFFA2E2C1),
    outline = Color(0xFF788C83),
    outlineVariant = Color(0xFFDCE4DD),
    error = Color(0xFFAB463A),
)

private val darkColors = darkColorScheme(
    background = Color(0xFF101916),
    onBackground = Color(0xFFE6F0EA),
    surface = Color(0xFF1B2824),
    onSurface = Color(0xFFE6F0EA),
    surfaceContainerLowest = Color(0xFF101916),
    surfaceContainerLow = Color(0xFF15201D),
    surfaceContainer = Color(0xFF23332D),
    surfaceContainerHigh = Color(0xFF2A3C35),
    surfaceContainerHighest = Color(0xFF334940),
    surfaceVariant = Color(0xFF263830),
    onSurfaceVariant = Color(0xFFB0C3B9),
    primary = Color(0xFF91D8B6),
    onPrimary = Color(0xFF0B372B),
    primaryContainer = Color(0xFF254D3E),
    onPrimaryContainer = Color(0xFFAEE6C9),
    secondaryContainer = Color(0xFF31483B),
    onSecondaryContainer = Color(0xFFDAEEE4),
    secondary = Color(0xFFADC4B9),
    onSecondary = Color(0xFF14261F),
    inverseSurface = Color(0xFFE1EEE6),
    inverseOnSurface = Color(0xFF203730),
    inversePrimary = Color(0xFF195C47),
    outline = Color(0xFF879F93),
    outlineVariant = Color(0xFF33453E),
    error = Color(0xFFFFAB9F),
)

internal val panelShape = RoundedCornerShape(18.dp)
internal val controlShape = RoundedCornerShape(12.dp)

private val paceShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = controlShape,
    medium = panelShape,
    large = RoundedCornerShape(22.dp),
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
private val LocalFocusOutline = staticCompositionLocalOf { Color(0xFF88B9A1) }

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
internal fun ThemeMode.isDark() = when (this) {
    ThemeMode.System -> isSystemInDarkTheme()
    ThemeMode.Light -> false
    ThemeMode.Dark -> true
}

@Composable
internal fun PaceTheme(
    mode: ThemeMode,
    onDarkChange: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val dark = mode.isDark()
    SideEffect { onDarkChange(dark) }
    CompositionLocalProvider(
        LocalImportanceColors provides if (dark) darkImportanceColors else lightImportanceColors,
        LocalFocusOutline provides if (dark) Color(0xFF568671) else Color(0xFF88B9A1),
    ) {
        MaterialTheme(colorScheme = if (dark) darkColors else lightColors, shapes = paceShapes, content = content)
    }
}
