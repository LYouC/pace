package com.pace.app.feature.task.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.pace.app.feature.task.domain.Task
import com.pace.app.feature.task.domain.TaskTree

private const val MaxStepIndentation = 3
internal val TaskStatusTargetSize = 48.dp
internal val TaskStatusMarkSize = 20.dp

internal data class TaskCardRow(
    val task: Task,
    val groupId: String,
    val indentation: Int,
    val continuingLanes: List<Int>,
    val hasVisibleChildren: Boolean,
) {
    val depth get() = indentation.coerceAtMost(MaxStepIndentation)
    val startPadding get() = taskIndent(depth)
    val showParent get() = indentation == 0 || indentation > MaxStepIndentation
}

private data class TaskPath(val task: Task, val parents: List<String>, val indentation: Int) {
    val groupId get() = parents.firstOrNull() ?: task.id
}

internal fun taskCardRows(
    visible: List<Task>, visibleIds: Set<String>, tree: TaskTree, collapsed: Set<String> = emptySet(),
): List<TaskCardRow> {
    val paths = visible.mapNotNull { task ->
        val ancestors = tree.ancestorsOf(task).takeWhile { it.id in visibleIds }.toList()
        if (ancestors.any { it.id in collapsed }) return@mapNotNull null
        TaskPath(task, ancestors.takeLast(MaxStepIndentation).asReversed().map(Task::id), ancestors.size)
    }
    val lastChild = paths.mapNotNull { path -> path.parents.lastOrNull()?.let { it to path.task.id } }.toMap()
    // A step whose parent was filtered out has its own card. Keep each remaining tree together.
    return paths.groupBy(TaskPath::groupId).values.flatMap { group ->
        group.map { path ->
            val ids = path.parents + path.task.id
            val continuingLanes = path.parents.indices.filter { index -> lastChild[ids[index]] != ids[index + 1] }
            TaskCardRow(path.task, path.groupId, path.indentation, continuingLanes, path.task.id in lastChild)
        }
    }
}

private fun taskIndent(depth: Int) = if (depth == 0) 0.dp else (4 + depth * 16).dp

internal fun DrawScope.branchXFromStart(inset: Dp): Float =
    if (layoutDirection == LayoutDirection.Ltr) inset.toPx() else size.width - inset.toPx()

private fun DrawScope.branchX(depth: Int) = branchXFromStart(taskIndent(depth) + TaskStatusTargetSize / 2)

internal fun DrawScope.drawBranchToChild(color: Color, parentX: Float, endX: Float, continues: Boolean) {
    val stroke = 1.dp.toPx()
    if (continues) {
        drawLine(color, Offset(parentX, 0f), Offset(parentX, size.height), stroke)
        drawLine(color, Offset(parentX, center.y), Offset(endX, center.y), stroke)
    } else {
        val radius = 4.dp.toPx()
        val bendX = if (endX < parentX) parentX - radius else parentX + radius
        val elbow = Path().apply {
            moveTo(parentX, 0f)
            lineTo(parentX, center.y - radius)
            quadraticTo(parentX, center.y, bendX, center.y)
            lineTo(endX, center.y)
        }
        drawPath(elbow, color, style = Stroke(stroke))
    }
}

internal fun DrawScope.drawBranchFromParent(color: Color, x: Float, iconSize: Dp, markerCenterY: Float = center.y) {
    val start = markerCenterY + (iconSize / 2 + 3.dp).toPx()
    drawLine(color, Offset(x, start), Offset(x, size.height), 1.dp.toPx())
}

internal fun Modifier.taskCardBranch(row: TaskCardRow, color: Color, statusTopAligned: Boolean): Modifier = drawBehind {
    val stroke = 1.dp.toPx()
    val nodeX = branchX(row.depth)
    val markerGap = (TaskStatusMarkSize / 2 + 3.dp).toPx()
    val direction = if (layoutDirection == LayoutDirection.Ltr) 1f else -1f
    val parentLane = row.depth - 1

    row.continuingLanes.forEach { lane ->
        if (lane != parentLane) {
            val x = branchX(lane)
            drawLine(color, Offset(x, 0f), Offset(x, size.height), stroke)
        }
    }
    if (parentLane >= 0) {
        drawBranchToChild(color, branchX(parentLane), nodeX - direction * markerGap, parentLane in row.continuingLanes)
    }
    if (row.hasVisibleChildren) {
        val markerCenterY = if (statusTopAligned) (TaskStatusTargetSize / 2).toPx() else center.y
        drawBranchFromParent(color, nodeX, TaskStatusMarkSize, markerCenterY)
    }
}
