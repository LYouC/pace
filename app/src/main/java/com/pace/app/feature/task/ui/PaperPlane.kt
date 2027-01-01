package com.pace.app.feature.task.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

@Composable
internal fun PaperPlane() {
    val colors = MaterialTheme.colorScheme
    val flight = remember { Animatable(0f) }
    LaunchedEffect(Unit) { flight.animateTo(1f, tween(620)) }
    Canvas(Modifier.size(160.dp, 88.dp)) {
        val progress = flight.value
        val ink = colors.primary
        scale(size.width / 160, pivot = Offset.Zero) {
            drawCircle(colors.primaryContainer.copy(alpha = 0.6f), 36f, Offset(83f, 42f))
            drawCircle(Color(0xFFF3BA61), 5f, Offset(52f, 19f))
            drawCircle(ink.copy(alpha = 0.35f), 2f, Offset(128f, 53f))
            drawCircle(ink.copy(alpha = 0.55f), 1.5f, Offset(36f, 34f))
            val trail = Path().apply {
                moveTo(6f, 65f)
                cubicTo(25f, 88f, 61f, 64f, 46f, 54f)
                cubicTo(31f, 44f, 34f, 91f, 80f, 61f)
            }
            drawPath(trail, ink, alpha = progress * 0.66f, style = Stroke(
                width = 1.6f, cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 5f), 16f * (1 - progress)),
            ))
            translate(-18f * (1 - progress), 10f * (1 - progress)) {
                fun fold(ax: Float, ay: Float, bx: Float, by: Float, color: Color) {
                    drawPath(Path().apply {
                        moveTo(129f, 9f)
                        lineTo(ax, ay)
                        lineTo(bx, by)
                        close()
                    }, color)
                }
                fold(56f, 36f, 80f, 45f, lerp(ink, colors.primaryContainer, 0.5f))
                fold(80f, 45f, 84f, 66f, colors.onPrimaryContainer)
                drawPath(Path().apply {
                    moveTo(84f, 66f)
                    lineTo(87f, 48f)
                    lineTo(100f, 54f)
                }, lerp(ink, colors.primaryContainer, 0.3f))
                fold(87f, 48f, 111f, 59f, ink)
            }
        }
    }
}
