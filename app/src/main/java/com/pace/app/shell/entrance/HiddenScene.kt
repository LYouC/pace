package com.pace.app.shell.entrance

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pace.app.PaceApplication
import com.pace.app.core.designsystem.LocalDarkTheme
import kotlinx.coroutines.delay

@Composable
internal fun HiddenSceneSetting() {
    val preferences = (LocalContext.current.applicationContext as? PaceApplication)?.preferences ?: return
    val enabled by preferences.hiddenScene.collectAsStateWithLifecycle()
    var practice by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch) {
            if (it) practice = true else preferences.setHiddenScene(false)
        }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("隐境", style = MaterialTheme.typography.bodyMedium)
            Text(if (enabled) "重新启动时先显示风景" else "试一试，用风景藏起工作台",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = enabled, onCheckedChange = null)
    }
    if (practice) {
        Dialog(
            onDismissRequest = { practice = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            BoxWithConstraints {
                val wide = maxWidth > maxHeight
                HiddenScene(demo = true) {
                    preferences.setHiddenScene(true)
                    practice = false
                }
                Surface(
                    Modifier.align(if (wide) Alignment.TopStart else Alignment.TopCenter)
                        .widthIn(max = if (wide) maxWidth * 0.44f else maxWidth)
                        .safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                ) {
                    Row(Modifier.padding(start = 18.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f, fill = false)) {
                            Text(if (LocalDarkTheme.current) "月影拖向月亮，花心拖向太阳" else "花心拖向太阳，月影拖向月亮",
                                style = MaterialTheme.typography.titleSmall.copy(lineBreak = LineBreak.Heading))
                            Text("松手开启隐境。通知和最近任务仍可见。",
                                style = MaterialTheme.typography.bodySmall.copy(lineBreak = LineBreak.Heading))
                        }
                        TextButton(onClick = { practice = false }) { Text("取消") }
                    }
                }
            }
        }
    }
}

internal class SceneLayout(width: Float, height: Float, dark: Boolean, density: Float) {
    val unit = minOf(width, height)
    val sky = Offset(width * if (dark) 0.56f else 0.62f, height * 0.33f)
    val light = Offset(if (dark) sky.x else width * 0.48f, height * 0.71f)
    private val radius = maxOf(30f * density, unit * 0.088f).coerceAtMost(height * 0.14f)
    fun picksUp(point: Offset) = (point - light).getDistance() <= radius
    fun lands(point: Offset) = (point - sky).getDistance() <= radius * 1.24f
}

internal data class SceneTouch(val point: Offset, val time: Float)

@Composable
internal fun HiddenScene(
    demo: Boolean = false, onAbout: (() -> Unit)? = null, onLedger: (() -> Unit)? = null, onEnter: () -> Unit,
) {
    val dark = LocalDarkTheme.current
    var seconds by remember { mutableFloatStateOf(0f) }
    var carried by remember { mutableStateOf<Offset?>(null) }
    val touches = remember { mutableStateListOf<SceneTouch>() }
    val enter by rememberUpdatedState(onEnter)
    val about by rememberUpdatedState(onAbout)
    val ledger by rememberUpdatedState(onLedger)
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { seconds = (it - start) / 1_000_000_000f }
            delay(24)
        }
    }
    Box(Modifier.fillMaxSize().semantics {
        contentDescription = if (dark) "湖上月色" else "晴风草甸"
        customActions = buildList {
            add(CustomAccessibilityAction(if (dark) "送月影回夜空" else "送花心到太阳") {
                enter()
                true
            })
            if (about != null) add(CustomAccessibilityAction(if (dark) "月落湖面" else "日照花心") {
                about?.invoke()
                true
            })
            if (ledger != null) add(CustomAccessibilityAction(if (dark) "向右轻推月影" else "向右轻推花心") {
                ledger?.invoke()
                true
            })
        }
    }.pointerInput(dark) {
        awaitEachGesture {
            val layout = SceneLayout(size.width.toFloat(), size.height.toFloat(), dark, density)
            val down = awaitFirstDown()
            val pickup = layout.picksUp(down.position)
            val reverse = about != null && layout.lands(down.position)
            var last = down.position
            fun touch(point: Offset) {
                if (pickup || reverse) carried = point
                if (touches.size == 10) touches.removeAt(0)
                touches.add(SceneTouch(point, seconds))
                last = point
            }
            down.consume()
            touch(last)
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.singleOrNull() ?: break
                    if (change.isConsumed || change.id != down.id) break
                    if (change.changedToUp()) {
                        val delta = change.position - down.position
                        when {
                            pickup && layout.lands(change.position) -> enter()
                            reverse && layout.picksUp(change.position) -> about?.invoke()
                            pickup && delta.x >= size.width * 0.24f &&
                                kotlin.math.abs(delta.y) < layout.unit * 0.13f -> ledger?.invoke()
                        }
                        change.consume()
                        break
                    }
                    if ((change.position - last).getDistance() > 12.dp.toPx()) touch(change.position)
                    if (pickup || reverse) carried = change.position
                    change.consume()
                }
            } finally {
                carried = null
            }
        }
    }) {
        Canvas(Modifier.matchParentSize().graphicsLayer()) { drawBackdrop(dark) }
        Canvas(Modifier.matchParentSize()) { drawScene(dark, seconds, touches, carried, demo) }
    }
}
