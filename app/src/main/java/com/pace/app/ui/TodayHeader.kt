package com.pace.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.pace.app.core.designsystem.panelShape
import com.pace.app.data.Energy
import com.pace.app.data.statusLabel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val todayFormat = DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.CHINA)

@Composable
internal fun TodayHeader(date: LocalDate, energy: Energy?, onEnergyChange: (Energy?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val night = colors.surface.luminance() < 0.5f
    val lift by animateFloatAsState(
        when (energy) {
            Energy.High -> 1f
            Energy.Steady -> 0.65f
            null -> 0.45f
            Energy.Tired -> 0.2f
            Energy.Recovering -> 0f
        }, tween(720),
    )
    Box(Modifier.fillMaxWidth().clip(panelShape).background(skyColor(night))) {
        Landscape(Modifier.align(Alignment.BottomEnd).fillMaxWidth().height(84.dp), night, lift = { lift })
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, end = 14.dp, bottom = 54.dp),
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

private fun skyColor(night: Boolean) = if (night) Color(0xFF162E39) else Color(0xFFD9EFEC)

// The theme picker shares the same miniature scene. Split the system swatch at the waterline's midpoint.
@Composable
internal fun Landscape(modifier: Modifier, night: Boolean, split: Boolean = false, lift: () -> Float = { 0.5f }) {
    Canvas(modifier) {
        drawLake(night, lift())
        if (split) clipRect(left = size.width / 2) { drawLake(!night, lift()) }
    }
}

private fun DrawScope.drawLake(night: Boolean, lift: Float) {
    val w = size.width
    val h = size.height
    fun point(x: Float, y: Float) = Offset(w * x, h * y)
    val sky = skyColor(night)
    val haze = if (night) Color(0xFF476170) else Color(0xFFFFEAC7)
    val light = if (night) Color(0xFFFFF2CB) else Color(0xFFFFB64E)
    val near = if (night) Color(0xFF0B232B) else Color(0xFF29665F)
    val far = if (night) Color(0xFF2D4A56) else Color(0xFFA1C9BE)
    val middle = if (night) Color(0xFF1A3741) else Color(0xFF619E90)
    val lake = if (night) Color(0xFF30555D) else Color(0xFFACD9CE)
    drawRect(Brush.verticalGradient(listOf(sky, haze), endY = h * 0.76f))
    val sun = point(0.62f, 0.49f - lift * 0.21f)
    val radius = h * 0.155f
    drawCircle(Brush.radialGradient(listOf(light.copy(alpha = 0.35f), light.copy(alpha = 0f)), sun, radius * 3),
        radius * 3, sun)
    drawCircle(light, radius, sun)
    if (night) {
        drawCircle(Color(0xFF304956), radius * 0.86f, sun + Offset(radius * 0.38f, -radius * 0.23f))
        for ((x, y) in listOf(0.46f to 0.28f, 0.52f to 0.12f, 0.75f to 0.22f, 0.81f to 0.32f, 0.92f to 0.18f)) {
            drawCircle(light, h * 0.011f, point(x, y))
        }
    } else {
        fun bird(x: Float, y: Float, span: Float) {
            val center = point(x + lift * 0.05f, y - lift * 0.08f)
            val wing = h * span
            drawPath(Path().apply {
                moveTo(center.x - wing, center.y - wing * 0.5f)
                quadraticTo(center.x - wing * 0.35f, center.y - wing * 0.6f, center.x, center.y)
                quadraticTo(center.x + wing * 0.35f, center.y - wing * 0.8f, center.x + wing, center.y - wing * 0.7f)
                quadraticTo(center.x + wing * 0.4f, center.y - wing * 0.45f, center.x, center.y + wing * 0.4f)
                close()
            }, near)
        }
        bird(0.46f, 0.34f, 0.065f)
        bird(0.5f, 0.23f, 0.048f)
    }

    // Successive ridges frame a clear band of water for the reflected light.
    drawPath(Path().apply {
        moveTo(0f, h * 0.74f)
        cubicTo(w * 0.32f, h * 0.93f, w * 0.35f, h * 0.3f, w * 0.5f, h * 0.52f)
        cubicTo(w * 0.68f, h * 0.8f, w * 0.72f, h * 0.18f, w * 0.84f, h * 0.38f)
        lineTo(w, h * 0.63f)
        lineTo(w, h)
        lineTo(0f, h)
    }, far)
    drawPath(Path().apply {
        moveTo(0f, h * 0.62f)
        cubicTo(w * 0.3f, h * 0.36f, w * 0.4f, h * 0.85f, w * 0.68f, h * 0.66f)
        cubicTo(w * 0.85f, h * 0.53f, w * 0.91f, h * 0.3f, w, h * 0.32f)
        lineTo(w, h)
        lineTo(0f, h)
    }, middle)
    drawRect(Brush.verticalGradient(listOf(haze, lake), h * 0.72f, h), topLeft = point(0f, 0.72f))
    repeat(6) { index ->
        val y = 0.735f + index * 0.045f
        val x = 0.62f + if (index % 2 == 0) 0.008f else -0.008f
        val length = 0.064f - index * 0.008f
        drawLine(light.copy(alpha = 0.72f), point(x - length, y), point(x + length, y), h * 0.015f)
    }
    drawPath(Path().apply {
        moveTo(0f, h * 0.73f)
        cubicTo(w * 0.23f, h * 0.64f, w * 0.28f, h * 0.93f, w * 0.49f, h)
        lineTo(0f, h)
        moveTo(w, h * 0.54f)
        cubicTo(w * 0.85f, h * 0.52f, w * 0.88f, h * 0.72f, w * 0.7f, h * 0.8f)
        lineTo(w, h * 0.83f)
    }, near)
    fun pine(x: Float, base: Float, height: Float) {
        val root = point(x, base)
        val tree = h * height
        drawPath(Path().apply {
            moveTo(root.x, root.y - tree)
            for (side in listOf(1, -1)) {
                moveTo(root.x, root.y - tree)
                for (i in 0..2) {
                    val dx = side * tree * (0.1f + i * 0.045f)
                    val y = root.y - tree * (0.52f - i * 0.26f)
                    lineTo(root.x + dx, y)
                    lineTo(root.x + dx * 0.45f, y - tree * 0.04f)
                }
                lineTo(root.x, root.y)
            }
        }, near)
    }
    pine(0.83f, 0.73f, 0.22f)
    pine(0.875f, 0.68f, 0.34f)
    pine(0.93f, 0.63f, 0.46f)
    pine(0.978f, 0.62f, 0.3f)
}
