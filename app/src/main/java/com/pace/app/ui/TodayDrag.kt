package com.pace.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.pace.app.domain.Task
import com.pace.app.domain.TodayAction

internal class TodayDrag {
    private var position by mutableStateOf<Offset?>(null)
    var action by mutableStateOf<TodayAction?>(null)
        private set

    val handles = mutableMapOf<String, TodayDragHandle>()
    val regions = mutableStateMapOf<String, Pair<TodayAction, Rect>>()

    fun start(action: TodayAction) {
        this.action = action
    }

    fun move(point: Offset?) {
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
                drag.start(handle.action)
                val released = drag(press.id) { change ->
                    change.consume()
                    drag.move(coordinates?.takeIf(LayoutCoordinates::isAttached)?.localToRoot(change.position))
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
    content: @Composable () -> Unit,
) {
    DisposableEffect(drag, id) {
        onDispose { drag.regions.remove(id) }
    }
    val highlight = if (drag.over(id)) {
        Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp))
    } else Modifier
    Box(
        Modifier.fillMaxWidth()
            .onGloballyPositioned { drag.regions[id] = action to it.boundsInRoot() }
            .then(highlight),
    ) { content() }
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
