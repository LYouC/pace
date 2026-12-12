package com.pace.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pace.app.domain.Task
import com.pace.app.domain.TodayAction
import kotlin.math.roundToInt

internal class TodayDrag {
    private var position by mutableStateOf<Offset?>(null)
    var action by mutableStateOf<TodayAction?>(null)
        private set

    var source by mutableStateOf<String?>(null)
        private set
    var pointer by mutableStateOf(Offset.Zero)
        private set

    val handles = mutableMapOf<String, TodayDragHandle>()
    val regions = mutableStateMapOf<String, Pair<TodayAction, Rect>>()
    val canDrop by derivedStateOf { regions.keys.any(::over) }

    fun start(handle: TodayDragHandle, local: Offset) {
        pointer = local
        action = handle.action
        source = handle.task.id
    }

    fun move(local: Offset, point: Offset?) {
        pointer = local
        position = point
    }

    fun edgeSpeed(viewport: Rect, edge: Float, maxSpeed: Float): Float {
        val point = position ?: return 0f
        if (!viewport.contains(point)) return 0f
        val band = minOf(edge, viewport.height / 2)
        val top = (1 - (point.y - viewport.top) / band).coerceAtLeast(0f)
        val bottom = (1 - (viewport.bottom - point.y) / band).coerceAtLeast(0f)
        return (bottom - top) * maxSpeed
    }

    fun over(id: String): Boolean {
        val point = position ?: return false
        val region = regions[id] ?: return false
        return region.first == action && region.second.contains(point)
    }

    fun finish(release: Offset?): Boolean {
        if (position != null) position = release
        val accepted = regions.keys.any(::over)
        cancel()
        return accepted
    }

    fun cancel() {
        action = null
        source = null
        position = null
    }
}

internal data class TodayDragHandle(val task: Task, val action: TodayAction, val bounds: Rect)

@Composable
internal fun Modifier.todayDragLayer(
    drag: TodayDrag,
    list: LazyListState,
    onDrop: (Task, TodayAction) -> Unit,
): Modifier {
    var coordinates: LayoutCoordinates? by remember { mutableStateOf(null) }
    val haptics = LocalHapticFeedback.current
    val onDropUpdated by rememberUpdatedState(onDrop)
    val edge = with(LocalDensity.current) { 64.dp.toPx() }
    val speed = with(LocalDensity.current) { 1200.dp.toPx() }
    LaunchedEffect(drag, list, drag.action, edge, speed) {
        if (drag.action == null) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (drag.action != null) {
            val frame = withFrameNanos { it }
            val seconds = (frame - previous).coerceAtMost(32_000_000L) / 1_000_000_000f
            previous = frame
            val bounds = coordinates?.takeIf(LayoutCoordinates::isAttached)?.boundsInRoot() ?: continue
            val distance = drag.edgeSpeed(bounds, edge, speed) * seconds
            if (distance != 0f) list.scrollBy(distance)
        }
    }
    // Keep the gesture on the list so the active row can leave the viewport.
    return this.onGloballyPositioned { coordinates = it }.pointerInput(drag) {
        try {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val viewport = coordinates?.takeIf(LayoutCoordinates::isAttached) ?: return@awaitEachGesture
                val start = viewport.localToRoot(down.position)
                val handle = drag.handles.values.firstOrNull { it.bounds.contains(start) } ?: return@awaitEachGesture
                val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                drag.start(handle, press.position)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                val released = drag(press.id) { change ->
                    change.consume()
                    drag.move(change.position, coordinates?.takeIf(LayoutCoordinates::isAttached)?.localToRoot(change.position))
                }
                if (released) {
                    val release = currentEvent.changes.firstOrNull { it.changedToUp() }
                    release?.consume()
                    val point = release?.let { coordinates?.takeIf(LayoutCoordinates::isAttached)?.localToRoot(it.position) }
                    if (drag.finish(point)) onDropUpdated(handle.task, handle.action)
                } else drag.cancel()
            }
        } finally {
            drag.cancel()
        }
    }
}

@Composable
internal fun TodayDropRegion(
    drag: TodayDrag,
    id: String,
    action: TodayAction,
    modifier: Modifier = Modifier,
    content: @Composable (highlighted: Boolean) -> Unit,
) {
    DisposableEffect(drag, id) {
        onDispose { drag.regions.remove(id) }
    }
    val pickedUp = drag.source?.let { id == "pending/$it" || id == "recent/$it" } == true
    val scale by animateFloatAsState(if (pickedUp) 0.97f else 1f)
    val highlighted by remember(drag, id) { derivedStateOf { drag.over(id) } }
    val highlight = if (highlighted) {
        Modifier.background(MaterialTheme.colorScheme.primaryContainer, panelShape)
    } else Modifier
    Box(
        modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale }
            .onGloballyPositioned { drag.regions[id] = action to it.boundsInRoot() }
            .then(highlight),
    ) { content(highlighted) }
}

// The hint stays in the viewport when auto-scroll moves the source card off screen.
@Composable
internal fun TodayDragHint(drag: TodayDrag) {
    val target = when (drag.action) {
        TodayAction.Enqueue -> "待推进"
        TodayAction.Defer -> "近期任务"
        else -> return
    }
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (drag.canDrop) colors.primary else colors.inverseSurface)
    val ink by animateColorAsState(if (drag.canDrop) colors.onPrimary else colors.inverseOnSurface)
    Box(Modifier.fillMaxSize()) {
        Text(
            if (drag.canDrop) "松开移入「$target」" else "拖到「$target」",
            Modifier.clearAndSetSemantics { }.layout { measurable, constraints ->
                val hint = measurable.measure(constraints)
                layout(hint.width, hint.height) {
                    val point = drag.pointer
                    val x = point.x.roundToInt() - hint.width / 2
                    val y = point.y.roundToInt() - hint.height - 36.dp.roundToPx()
                    hint.place(
                        x.coerceIn(0, constraints.maxWidth - hint.width),
                        y.coerceIn(0, constraints.maxHeight - hint.height),
                    )
                }
            }.background(fill, controlShape).padding(horizontal = 14.dp, vertical = 10.dp),
            color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun Modifier.todayDragHandle(
    drag: TodayDrag,
    task: Task,
    action: TodayAction,
): Modifier {
    DisposableEffect(drag, task.id) {
        onDispose { drag.handles.remove(task.id) }
    }
    return onGloballyPositioned { drag.handles[task.id] = TodayDragHandle(task, action, it.boundsInRoot()) }
}
