package com.pace.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.pace.app.data.Energy
import com.pace.app.data.statusLabel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val todayFormat = DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.CHINA)

@Composable
internal fun TodayHeader(date: LocalDate, energy: Energy?, onEnergyChange: (Energy?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val sky = lerp(colors.surface, colors.primaryContainer, 0.65f)
    Box(Modifier.fillMaxWidth().clip(panelShape).background(sky)) {
        Horizon(sky, Modifier.align(Alignment.BottomEnd).fillMaxWidth().height(58.dp))
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                PageHeading("今日任务")
                Text(
                    date.format(todayFormat),
                    Modifier.clearAndSetSemantics { text = AnnotatedString("${date.year}年${date.format(todayFormat)}") },
                    style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer,
                )
            }
            ChoiceMenu(
                energy, listOf(null) + Energy.entries, { it.statusLabel }, placeholder = "今日状态",
                indicatorColor = when (energy) {
                    Energy.High, Energy.Steady -> colors.primary
                    Energy.Tired, Energy.Recovering -> carriedArrangementColor
                    null -> colors.outline
                },
                accessibilityLabel = "今日精力状态", onChange = onEnergyChange,
            )
        }
    }
}

// Keep the foreground below the date, even when the header wraps at large font sizes.
@Composable
private fun Horizon(sky: Color, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val ink = colors.primary
    val sun = if (colors.surface.luminance() > 0.5f) Color(0xFFF2BF71) else Color(0xFFFFE1A6)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawCircle(sun, 10.dp.toPx(), Offset(w * 0.61f, h * 0.48f))
        fun ridge(start: Float, crest: Float, end: Float, opacity: Float) {
            val path = Path().apply {
                moveTo(w * start, h)
                cubicTo(w * (start + 0.17f), h * 0.94f, w * 0.59f, h * crest, w * 0.72f, h * 0.73f)
                cubicTo(w * 0.84f, h * 0.78f, w * 0.91f, h * end, w, h * end)
                lineTo(w, h)
                close()
            }
            val base = if (start == 0f) sky else sky.copy(alpha = 0f)
            drawPath(path, Brush.horizontalGradient(listOf(base, lerp(sky, ink, opacity)), startX = w * start))
        }
        ridge(0f, 0.19f, 0.43f, 0.29f)
        ridge(0.16f, 0.73f, 0.62f, 0.44f)
        val slope = Path().apply {
            moveTo(w * 0.43f, h)
            cubicTo(w * 0.8f, h * 0.97f, w * 0.87f, h * 0.67f, w, h * 0.76f)
            lineTo(w, h)
            close()
        }
        drawPath(slope, ink.copy(alpha = 0.56f))
    }
}
