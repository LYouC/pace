package com.pace.app.shell.entrance

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.*
import kotlin.random.Random

private val glow = Color(0xffffefba)
private val ivory = Color(0xfffffce4)
private val samples = Random(37).run { FloatArray(4096) { nextFloat() } }
private fun noise(i: Int) = samples[i % samples.size]
private fun DrawScope.at(x: Float, y: Float) = Offset(size.width * x, size.height * y)

private fun DrawScope.halo(p: Offset, r: Float, color: Color) {
    drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), p, r), r, p)
}

internal fun DrawScope.drawBackdrop(night: Boolean) {
    val scene = SceneLayout(size.width, size.height, night, density)
    if (night) lakeBackdrop(scene) else meadowBackdrop(scene)
}

internal fun DrawScope.drawScene(
    night: Boolean, time: Float, touches: List<SceneTouch>, carried: Offset?, demo: Boolean,
) {
    val scene = SceneLayout(size.width, size.height, night, density)
    val u = scene.unit
    if (night) moonlitLake(scene, time) else meadow(scene, time, touches)
    for ((p, started) in touches) {
        val age = (time - started) / 1.45f
        if (age !in 0f..1f) continue
        val fade = 1f - age
        if (night && p.y > size.height * 0.52f) {
            repeat(3) {
                val r = u * (age - it * 0.11f) * 0.24f
                if (r > 0f) drawOval(ivory.copy(alpha = fade * 0.65f), p - Offset(r, r * 0.27f),
                    Size(2 * r, r * 0.54f), style = Stroke(u * 0.003f * fade))
            }
        }
        repeat(6) {
            val x = age * (noise(it + 5) - if (night) 0.5f else 0.2f)
            val q = p + Offset(x, -age * noise(it)) * (u * 0.29f)
            if (night) drawCircle(glow.copy(alpha = fade), u * 0.004f * fade, q)
            else seed(q, u * 0.039f, x * 150f, fade)
        }
    }
    val cycle = (time % 3.4f) / 3.4f
    val progress = ((cycle - 0.18f) / 0.55f).coerceIn(0f, 1f)
    if (carried != null || demo && cycle < 0.82f) {
        val p = carried ?: lerp(scene.light, scene.sky, progress * progress * (3 - 2 * progress))
        halo(p, u * 0.16f, glow.copy(alpha = 0.85f))
        drawCircle(ivory, u * 0.022f, p)
        if (carried == null) {
            drawCircle(Color(0x990b4445), u * 0.044f, p, style = Stroke(u * 0.004f))
            drawCircle(Color.White, u * 0.04f, p, style = Stroke(u * 0.005f))
        }
    }
}

private fun DrawScope.lakeBackdrop(scene: SceneLayout) {
    val u = scene.unit
    val moon = scene.sky
    val r = u * 0.077f
    val horizon = size.height * 0.52f
    drawRect(Brush.verticalGradient(listOf(Color(0xff09162f), Color(0xff203867),
        Color(0xff516c95), Color(0xffe7b49c)), endY = horizon))
    halo(at(0.15f, 0.23f), u * 0.55f, Color(0x363cc6d8))
    halo(moon, r * 4.6f, Color(0x40fff6dd))
    halo(moon, r * 1.65f, Color(0x44ffedbd))
    val crescent = Path().apply {
        moveTo(-0.17f * r, -r)
        cubicTo(-1.58f * r, -0.62f * r, -1.08f * r, 1.39f * r, 0.38f * r, 0.9f * r)
        quadraticTo(0.9f * r, 0.69f * r, r, 0.17f * r)
        cubicTo(0.28f * r, 0.6f * r, -0.59f * r, -0.19f * r, -0.17f * r, -r)
        close()
    }
    translate(moon.x, moon.y) { drawPath(crescent, ivory) }

    // Each shoreline has a smaller, darker reflection below it.
    val ranges = listOf(Color(0xff66688a), Color(0xff394e78), Color(0xff1f385c), Color(0xff112944))
    ranges.forEachIndexed { layer, color ->
        val ridge = Path()
        val base = horizon + layer * size.height * 0.009f
        ridge.moveTo(0f, base)
        repeat(161) { i ->
            val x = i / 160f
            val edge = abs(x - 0.56f) * 1.9f
            val peak = abs(sin(x * 9f + layer * 2.2f)) + 0.38f * sin(x * 25f + layer)
            val h = (0.094f - layer * 0.039f + edge * (0.13f + peak * 0.12f) +
                noise(i + layer * 200) * 0.018f + sin(i * 0.73f) * 0.009f).coerceAtLeast(0f) * u
            val p = Offset(x * size.width, base - h)
            ridge.lineTo(p.x, p.y)
            if (layer == 3 && h > u * 0.025f) pine(p, u * (0.018f + noise(i) * 0.046f), color)
        }
        ridge.lineTo(size.width, base)
        ridge.close()
        drawPath(ridge, color)
        if (layer == 0) {
            drawRect(Brush.verticalGradient(listOf(Color(0xff8195b8), Color(0xff345779),
                Color(0xff183654), Color(0xff081b33)), startY = horizon), Offset(0f, horizon))
        }
        withTransform({
            scale(1f, -0.49f, Offset(0f, base))
        }) { drawPath(ridge, color.copy(alpha = 0.42f)) }
    }
    repeat(14) {
        val p = at(0.135f + noise(it) * 0.14f, 0.543f - noise(it + 10) * 0.006f)
        halo(p, u * 0.014f, Color(0x66ffb665))
        drawCircle(glow, u * 0.0023f, p)
    }
    val ink = Color(0xff061627)
    repeat(2) { side ->
        repeat(36) { i ->
            val x = i * 0.009f
            val h = u * (0.02f + noise(i + 80 * side) * 0.29f) * (1f - x * 3)
            pine(at(if (side == 0) x else 1 - x, 1.07f - (0.32f - x) * (if (side == 0) 0.66f else 0.45f)), h, ink)
        }
    }
    drawPath(Path().apply {
        moveTo(0f, size.height * 0.84f)
        quadraticTo(size.width * 0.35f, size.height * 1.11f, size.width, size.height * 0.91f)
        lineTo(size.width, size.height)
        lineTo(0f, size.height)
    }, ink)
}

private fun DrawScope.moonlitLake(scene: SceneLayout, t: Float) {
    val u = scene.unit
    val moon = scene.sky
    repeat(156) { i ->
        val p = at(noise(i), noise(i + 216) * (0.42f - 0.29f * u / size.height * abs(noise(i) - 0.56f) * 2))
        if ((p - moon).getDistance() < u * 0.095f) return@repeat
        val shine = 0.64f + 0.32f * sin(t * 1.5f + i * 8f)
        val radius = u * (0.0008f + noise(670 + i).pow(5) * 0.0027f)
        drawCircle(ivory.copy(alpha = shine), radius, p)
        if (i % 17 == 0) {
            halo(p, u * 0.022f, glow.copy(alpha = 0.38f * shine))
            val d = Offset(0f, u * 0.009f * shine)
            drawLine(ivory.copy(alpha = shine), p - d, p + d, u * 0.0015f)
        }
    }
    repeat(180) { i ->
        val depth = noise(i + 70)
        val p = at(noise(i) + 0.009f * sin(i + t * 0.63f), 0.55f + depth * 0.39f)
        if (p.y > size.height * 0.84f && p.x !in size.width * 0.25f..size.width * 0.7f) return@repeat
        drawLine(Color(0x32619bb5), p, p + Offset(u * noise(i + 33) * 0.09f, 0f), u * (0.001f + depth * 0.002f))
    }
    halo(scene.light, u * 0.17f, Color(0x55ffe4a0))
    repeat(64) { i ->
        val depth = i / 64f
        val y = size.height * (0.533f + depth * 0.37f)
        val strength = exp(-abs(y - scene.light.y) / (u * 0.095f))
        val wave = sin(i * 6.87f + t * 1.8f)
        val x = moon.x + u * (wave * 0.022f + (noise(i + 21) - 0.5f) * (0.02f + depth * 0.18f))
        val half = u * (0.008f + 0.08f * strength) * (0.6f + noise(i) * 0.44f)
        val alpha = (0.27f + 0.71f * strength) * (0.74f + wave * 0.25f)
        drawLine(glow.copy(alpha = alpha), Offset(x - half, y), Offset(x + half, y),
            u * (0.002f + strength * 0.006f), StrokeCap.Round)
    }
}

private fun DrawScope.pine(root: Offset, h: Float, color: Color) {
    val tree = Path()
    tree.moveTo(root.x, root.y - h)
    for (side in 1 downTo -1 step 2) {
        for (i in if (side == 1) 1..6 else 6 downTo 1) {
            val y = root.y - h + i * h / 6
            val dx = side * h * (0.042f + i * 0.02f)
            if (side == -1 && i < 6) tree.lineTo(root.x + dx * 0.44f, y - h * 0.024f)
            tree.lineTo(root.x + dx, y)
            if (side == 1 && i < 6) tree.lineTo(root.x + dx * 0.44f, y - h * 0.024f)
        }
    }
    tree.close()
    drawPath(tree, color)
}

private fun DrawScope.meadowBackdrop(scene: SceneLayout) {
    val u = scene.unit
    val sun = scene.sky
    val radius = u * 0.084f
    drawRect(Brush.verticalGradient(listOf(Color(0xff72c5de), Color(0xffb8e5e5),
        Color(0xffffecc4)), endY = size.height * 0.53f))
    halo(sun, u * 0.56f, Color(0x99fff2aa))
    halo(sun, radius * 2, Color(0xaaffd982))
    drawCircle(Brush.verticalGradient(listOf(ivory, Color(0xffffda76)), sun.y - radius, sun.y + radius),
        radius, sun)
    val hills = listOf(Color(0xffa6c9bb), Color(0xff82b7a4), Color(0xff669e88), Color(0xffb4ce75),
        Color(0xff8aba65), Color(0xff559e67), Color(0xff317f60))
    hills.forEachIndexed { i, color ->
        val path = Path()
        path.moveTo(0f, size.height)
        repeat(101) { j ->
            val x = j * 0.01f
            val y = 0.489f + i * 0.045f + 0.043f * sin(x * 4.8f + i * 2.9f) +
                (if (i < 3) 0.014f * cos(x * 16f + i) + 0.007f * noise(j) else 0f)
            val p = at(x, y)
            path.lineTo(p.x, p.y)
            if (i == 3 && j in 14..28 || i == 4 && j in 83..96) {
                val h = u * (0.02f + noise(j) * 0.07f)
                drawOval(Color(0xff468668), p - Offset(h * 0.19f, h), Size(h * 0.38f, h * 1.4f))
            }
        }
        path.lineTo(size.width, size.height)
        path.close()
        drawPath(path, Brush.verticalGradient(listOf(color, Color(0xff18584e)),
            size.height * (0.48f + i * 0.045f), size.height * (0.79f + i * 0.045f)))
    }
}

private fun DrawScope.meadow(scene: SceneLayout, t: Float, touches: List<SceneTouch>) {
    val u = scene.unit
    repeat(5) { i ->
        val p = at((i * 0.39f + t * (0.003f + i * 0.00035f)) % 1.6f - 0.3f, 0.11f + i * 0.073f)
        val w = u * (0.23f + noise(i + 35) * 0.27f)
        val h = w * 0.19f
        translate(p.x, p.y) {
            drawPath(Path().apply {
                moveTo(-w, 0f)
                quadraticTo(-w * 0.7f, -h * 0.06f, -w * 0.54f, -h * 0.38f)
                quadraticTo(-w * 0.46f, -h * 0.58f, -w * 0.32f, -h * 0.5f)
                cubicTo(-w * 0.16f, -h * 1.4f, w * 0.08f, -h, w * 0.16f, -h * 0.47f)
                quadraticTo(w * 0.36f, -h * 0.63f, w * 0.48f, -h * 0.24f)
                lineTo(w, 0f)
                quadraticTo(0f, h * 0.15f, -w, 0f)
            }, Brush.verticalGradient(listOf(Color(0xbffffef1), Color(0x20fff9e9)), -h, 0f))
        }
    }
    repeat(4) { i ->
        val p = at(0.13f + i * 0.059f + sin(t * 0.14f) * 0.042f, 0.34f + noise(i + 22) * 0.06f)
        val w = u * (0.012f + noise(i) * 0.014f)
        val lift = w * (0.4f + sin(t * 2f + i) * 0.25f)
        translate(p.x, p.y) {
            drawPath(Path().apply {
                moveTo(-w, -lift)
                quadraticTo(-w * 0.5f, -lift, 0f, 0f)
                quadraticTo(w * 0.4f, -lift, w, -lift * 1.15f)
            }, Color(0xff487885), style = Stroke(u * 0.0028f, cap = StrokeCap.Round))
        }
    }
    // Foreground blades share the wind field and bend near a moving fingertip.
    val gust = touches.lastOrNull()?.takeIf { t - it.time < 1f }
    val blade = Path()
    repeat(440) { i ->
        val depth = i / 440f
        val p = at(noise(i + 100), 0.65f + depth * 0.41f + sin(noise(i + 100) * 7) * 0.026f)
        val h = u * (0.01f + depth * depth * 0.18f) * (0.4f + noise(i + 600))
        val wind = sin(t * 1.6f + p.x * 7f / u + depth * 3f)
        val bend = if (gust != null) {
            (1 - (p - gust.point).getDistance() / (u * 0.36f)).coerceAtLeast(0f) * (1 - (t - gust.time))
        } else 0f
        val x = (0.23f + wind * 0.26f + noise(i) - 0.5f + bend) * h
        val tip = p + Offset(x, -h * (1 - bend * 0.38f))
        val w = h * 0.043f
        blade.rewind()
        drawPath(blade.apply {
            moveTo(p.x - w, p.y)
            quadraticTo(p.x, p.y - h * 0.52f, tip.x, tip.y)
            quadraticTo(p.x + w * 2, p.y - h * 0.45f, p.x + w, p.y)
        }, if (i % 3 == 0) Color(0x997fb958) else Color(0x8a24634b))
        if (i % 4 == 0) {
            val r = u * (0.002f + depth * noise(i + 400) * 0.011f)
            drawCircle(if (i % 12 == 0) Color(0xffffcb53) else Color(0xfffcf8d6), r, tip)
            drawCircle(Color(0xffefad37), r * 0.45f, tip)
        }
    }
    val flower = scene.light + Offset(sin(t * 1.2f) * u * 0.011f, 0f)
    val stem = Path().apply {
        moveTo(size.width * 0.39f, size.height)
        quadraticTo(flower.x + u * 0.09f, flower.y + u * 0.26f, flower.x, flower.y)
    }
    drawPath(stem, Color(0xff376249), style = Stroke(u * 0.013f))
    drawPath(stem, Color(0xffbfce6a), style = Stroke(u * 0.006f))
    halo(flower, u * 0.17f, Color(0x78fff9bd))
    repeat(92) { i ->
        seed(flower, u * (0.061f + noise(i) * 0.045f), i * 137.51f + sin(t + i) * 3f, 0.89f)
    }
    drawCircle(Brush.radialGradient(listOf(Color(0xfffff799), Color(0xffffb729)), flower, u * 0.034f),
        u * 0.034f, flower)
    repeat(10) { i ->
        val x = (noise(i + 11) + t * 0.016f) % 1.2f - 0.1f
        val y = 0.42f + noise(i + 25) * 0.34f + 0.037f * sin(t * 0.85f + i * 8f)
        seed(at(x, y), u * (0.022f + noise(i) * 0.028f), 38f + sin(t + i) * 24f, 0.87f)
    }
}

private fun DrawScope.seed(p: Offset, length: Float, angle: Float, opacity: Float) {
    val tip = p - Offset(0f, length)
    val color = ivory.copy(alpha = opacity)
    rotate(angle, p) {
        drawLine(color, p, tip, length * 0.019f)
        repeat(7) { j ->
            val a = (j - 3) * 0.42f
            drawLine(color, tip, tip + Offset(sin(a), -cos(a)) * (length * 0.27f),
                length * 0.024f, StrokeCap.Round)
        }
    }
}
